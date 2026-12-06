package travelplanner.agents;

import jade.core.behaviours.Behaviour;
import jade.core.behaviours.ParallelBehaviour;
import jade.lang.acl.ACLMessage;
import jade.lang.acl.MessageTemplate;
import travelplanner.model.MessageFields;
import travelplanner.model.TripPart;
import travelplanner.model.TripRequest;
import travelplanner.negotiation.BuyerStrategy;
import travelplanner.negotiation.ConcessionStrategy;
import travelplanner.negotiation.NegotiationProtocol;
import travelplanner.negotiation.RankedPlan;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The Planner as buyer for one trip request, after the Recommender's ranking. Implements our Stage 1
 * design: "The Planner commits to a plan only after the outbound trip, the return trip and the
 * accommodation have all agreed on a price. If any part fails, it releases the others and tries the
 * next plan."
 *
 * For each plan of the ranking, best first (the alternatives are ranked, and the lowest cost is not
 * always the best contractor):
 *  1. Parallel negotiation: the parts without a deal yet are negotiated at the same time, one
 *     PartNegotiationBehaviour each inside a ParallelBehaviour that ends when all of them ended
 *     (an agent runs several behaviours concurrently).
 *  2. Commit: only when all three parts have a deal, the Planner awards the contracts, ACCEPT_PROPOSAL
 *     with the agreed price, and waits for INFORM (booked) or FAILURE (Contract Net award).
 *  3. Rollback: if a booking fails, the parts already booked get CANCEL and answer INFORM
 *     (Cancel meta-protocol).
 *  4. Fallback: a failed part (that seller for that part) is ruled out and the next plan of the ranking
 *     is tried. A deal already reached with a seller is reused by later plans, not negotiated again.
 *     This is the disagreement outcome d: without an agreement on this plan,
 *     the buyer still has the next one.
 * At the end every open offer that was not booked is released with REJECT_PROPOSAL and the Planner
 * gets the result for the user.
 *
 * A generic Behaviour with a step state machine; waiting uses block() or block(ms),
 * never Thread.sleep.
 */
class PlanNegotiationBehaviour extends Behaviour {

    /** How long to wait for the booking and cancel answers. */
    private static final long ANSWER_TIMEOUT_MS = 5000;

    /** The negotiation and booking of one part of a plan with one seller. */
    static final class Deal {
        final TripPart part;
        final ACLMessage proposal;          // the seller's PROPOSE answering the CFP
        final Map<String, String> fields;   // its offer fields (price, desc, negotiable, ...)
        final double askedPrice;
        double agreedPrice = Double.NaN;    // set when both sides agreed on a price
        int offers;                         // how many offers the buyer made
        String failure;                     // why there is no deal, or why the booking failed
        boolean booked;

        Deal(TripPart part, ACLMessage proposal) {
            this.part = part;
            this.proposal = proposal;
            this.fields = MessageFields.read(proposal.getContent());
            this.askedPrice = MessageFields.number(fields, "price");
        }

        String seller() {
            return proposal.getSender().getLocalName();
        }

        String conversationId() {
            return proposal.getConversationId();
        }

        boolean agreed() {
            return failure == null && !Double.isNaN(agreedPrice);
        }

        boolean finished() {
            return failure != null || !Double.isNaN(agreedPrice);
        }
    }

    private enum Step { NEXT_PLAN, WAIT_DEALS, COMMIT, WAIT_BOOKINGS, WAIT_CANCELS, DONE }

    private final PlannerAgent planner;
    private final String requestId;
    private final TripRequest trip;
    private final List<ACLMessage> proposals;
    private final List<RankedPlan> ranking;
    /** This request's negotiation messages: our protocol and a conversation-id of this request. */
    private final MessageTemplate template;

    /** Deals by part key + "/" + seller, kept across plans so a deal is reused. */
    private final Map<String, Deal> deals = new HashMap<>();
    /** Part key + "/" + seller pairs that failed: plans containing one are skipped. */
    private final Set<String> failed = new HashSet<>();
    /** Why earlier plans were dropped, for the user. */
    private final List<String> notes = new ArrayList<>();

    private Step step = Step.NEXT_PLAN;
    private int nextIndex;
    private RankedPlan plan;
    private List<Deal> planDeals = List.of();
    private boolean partsDone;
    private final Set<Deal> waiting = new HashSet<>();
    private long deadline;

    PlanNegotiationBehaviour(PlannerAgent planner, String requestId, TripRequest trip, List<ACLMessage> proposals,
                             List<RankedPlan> ranking) {
        super(planner);
        this.planner = planner;
        this.requestId = requestId;
        this.trip = trip;
        this.proposals = proposals;
        this.ranking = ranking;
        this.template = MessageTemplate.and(MessageTemplate.MatchProtocol(NegotiationProtocol.PROTOCOL),
                new MessageTemplate((MessageTemplate.MatchExpression) msg ->
                        requestId.equals(PlannerAgent.requestIdOf(msg))));
    }

    @Override
    public void action() {
        try {
            switch (step) {
                case NEXT_PLAN -> nextPlan();
                case WAIT_DEALS -> waitForDeals();
                case COMMIT -> commit();
                case WAIT_BOOKINGS -> waitForBookings();
                case WAIT_CANCELS -> waitForCancels();
                case DONE -> { }
            }
        } catch (RuntimeException e) {
            // an exception would stop the whole Planner, so only this request fails
            end(false, "Negotiation error: " + e.getMessage());
        }
    }

    @Override
    public boolean done() {
        return step == Step.DONE;
    }

    // 1. Pick the next plan that does not use a failed part and negotiate its open parts in parallel
    private void nextPlan() {
        plan = null;
        while (nextIndex < ranking.size() && plan == null) {
            RankedPlan candidate = ranking.get(nextIndex++);
            String unusable = unusablePart(candidate);
            if (unusable == null) {
                plan = candidate;
            } else if (!notes.isEmpty()) {
                notes.add("plan " + candidate.rank() + ": skipped, " + unusable + " already failed");
            }
        }
        if (plan == null) {
            end(false, "No plan could be agreed and booked." + notesText());
            return;
        }
        planDeals = new ArrayList<>();
        for (TripPart part : TripPart.values()) {
            String seller = plan.agent(part);
            planDeals.add(deals.computeIfAbsent(key(part, seller), k -> new Deal(part, proposalOf(part, seller))));
        }
        log("plan " + plan.rank() + " (score " + score(plan.score()) + "): out " + plan.agent(TripPart.OUTBOUND)
                + ", ret " + plan.agent(TripPart.RETURN) + ", stay " + plan.agent(TripPart.STAY));

        ParallelBehaviour parallel = new ParallelBehaviour(myAgent, ParallelBehaviour.WHEN_ALL) {
            @Override
            public int onEnd() {
                partsDone = true;
                PlanNegotiationBehaviour.this.restart(); // wake the coordinator up
                return 0;
            }
        };
        int started = 0;
        for (Deal deal : planDeals) {
            if (!deal.finished()) { // a deal from an earlier plan is reused
                parallel.addSubBehaviour(new PartNegotiationBehaviour(myAgent, deal, strategyFor(deal)));
                started++;
            }
        }
        if (started == 0) {
            step = Step.COMMIT;
            return;
        }
        partsDone = false;
        myAgent.addBehaviour(parallel);
        step = Step.WAIT_DEALS;
    }

    private void waitForDeals() {
        if (!partsDone) {
            block(); // restarted by the ParallelBehaviour's onEnd
            return;
        }
        List<String> problems = new ArrayList<>();
        for (Deal deal : planDeals) {
            if (!deal.agreed()) {
                failed.add(key(deal.part, deal.seller()));
                problems.add(deal.part.label() + " with " + deal.seller() + ": " + deal.failure);
            }
        }
        if (problems.isEmpty()) {
            step = Step.COMMIT;
        } else {
            drop(problems);
        }
    }

    // 2. All three parts agreed: award the contracts (ACCEPT_PROPOSAL = book at the agreed price)
    private void commit() {
        log("all parts agreed, booking plan " + plan.rank());
        waiting.clear();
        for (Deal deal : planDeals) {
            ACLMessage accept = deal.proposal.createReply();
            accept.setPerformative(ACLMessage.ACCEPT_PROPOSAL);
            accept.setProtocol(NegotiationProtocol.PROTOCOL);
            accept.setContent(NegotiationProtocol.price(deal.agreedPrice));
            myAgent.send(accept);
            deal.booked = false;
            waiting.add(deal);
        }
        deadline = System.currentTimeMillis() + ANSWER_TIMEOUT_MS;
        step = Step.WAIT_BOOKINGS;
    }

    private void waitForBookings() {
        ACLMessage answer = myAgent.receive(template);
        if (answer == null) {
            if (!timedOut()) {
                return;
            }
            for (Deal deal : waiting) {
                deal.failure = "no booking confirmation within " + ANSWER_TIMEOUT_MS / 1000 + " s";
            }
            waiting.clear();
        } else {
            Deal deal = waitingDeal(answer);
            if (deal == null) {
                return; // a late answer from an earlier step
            }
            if (answer.getPerformative() == ACLMessage.INFORM) {
                deal.booked = true;
                log(deal.part.label() + " booked with " + deal.seller());
            } else if (answer.getPerformative() == ACLMessage.FAILURE) {
                deal.failure = "booking failed: " + answer.getContent();
                log(deal.part.label() + " with " + deal.seller() + ": " + deal.failure);
            } else {
                return;
            }
            waiting.remove(deal);
        }
        if (!waiting.isEmpty()) {
            return;
        }
        if (planDeals.stream().allMatch(d -> d.booked)) {
            end(true, describeBookedPlan());
            return;
        }
        // 3. Rollback: cancel what was booked, then fall back to the next plan
        List<String> problems = new ArrayList<>();
        for (Deal deal : planDeals) {
            if (!deal.booked) {
                failed.add(key(deal.part, deal.seller()));
                problems.add(deal.part.label() + " with " + deal.seller() + ": " + deal.failure);
            }
        }
        notes.add("plan " + plan.rank() + ": " + String.join("; ", problems) + " (rolled back)");
        for (Deal deal : planDeals) {
            if (deal.booked) {
                ACLMessage cancel = deal.proposal.createReply();
                cancel.setPerformative(ACLMessage.CANCEL);
                cancel.setProtocol(NegotiationProtocol.PROTOCOL);
                myAgent.send(cancel);
                deal.booked = false;
                waiting.add(deal);
                log("rollback: CANCEL " + deal.part.label() + " with " + deal.seller());
            }
        }
        deadline = System.currentTimeMillis() + ANSWER_TIMEOUT_MS;
        step = waiting.isEmpty() ? Step.NEXT_PLAN : Step.WAIT_CANCELS;
    }

    private void waitForCancels() {
        ACLMessage answer = myAgent.receive(template);
        if (answer == null) {
            if (timedOut()) {
                waiting.clear();
                step = Step.NEXT_PLAN;
            }
            return;
        }
        Deal deal = waitingDeal(answer);
        if (deal != null) {
            waiting.remove(deal);
        }
        if (waiting.isEmpty()) {
            step = Step.NEXT_PLAN;
        }
    }

    // ---- helpers ---------------------------------------------------------------------------

    /** Records why the current plan was dropped and moves on to the next one. */
    private void drop(List<String> problems) {
        notes.add("plan " + plan.rank() + ": " + String.join("; ", problems));
        log("plan " + plan.rank() + " dropped, trying the next one");
        step = Step.NEXT_PLAN;
    }

    /** True when the time is up; otherwise blocks until the next message or the deadline. */
    private boolean timedOut() {
        long left = deadline - System.currentTimeMillis();
        if (left <= 0) {
            return true;
        }
        block(left);
        return false;
    }

    /** Releases the unbooked offers (REJECT_PROPOSAL), drops late messages and reports to the Planner. */
    private void end(boolean success, String text) {
        for (ACLMessage p : proposals) {
            boolean bookedHere = success && planDeals.stream().anyMatch(d -> d.proposal == p && d.booked);
            if (!bookedHere) {
                ACLMessage reject = p.createReply();
                reject.setPerformative(ACLMessage.REJECT_PROPOSAL);
                myAgent.send(reject);
            }
        }
        while (myAgent.receive(template) != null) {
            // late answers of this request, e.g. after a timeout: nothing waits for them any more
        }
        step = Step.DONE;
        planner.onNegotiationDone(requestId, success, text);
    }

    /** The buyer strategy for a part, or null when the price is not negotiated. */
    private BuyerStrategy strategyFor(Deal deal) {
        if (!trip.negotiationEnabled() || "no".equals(deal.fields.get("negotiable"))) {
            return null;
        }
        double partBudget = deal.part == TripPart.STAY ? trip.nights() * trip.maxHotelPerNightEur()
                : trip.maxTransportEur();
        return new BuyerStrategy(deal.askedPrice, partBudget, trip.priority());
    }

    /** Why the plan cannot be used (a part that failed before, e.g. "stay with hotel2"), or null. */
    private String unusablePart(RankedPlan candidate) {
        for (TripPart part : TripPart.values()) {
            String seller = candidate.agent(part);
            if (failed.contains(key(part, seller)) || proposalOf(part, seller) == null) {
                return part.label() + " with " + seller;
            }
        }
        return null;
    }

    private ACLMessage proposalOf(TripPart part, String seller) {
        for (ACLMessage p : proposals) {
            if (PlannerAgent.partOf(p) == part && p.getSender().getLocalName().equals(seller)) {
                return p;
            }
        }
        return null;
    }

    private Deal waitingDeal(ACLMessage answer) {
        for (Deal deal : waiting) {
            if (deal.conversationId().equals(answer.getConversationId())
                    && deal.proposal.getSender().equals(answer.getSender())) {
                return deal;
            }
        }
        return null;
    }

    private String describeBookedPlan() {
        StringBuilder sb = new StringBuilder(String.format(Locale.ROOT,
                "Selected plan: rank %d of %d, score %s at the asked prices%n", plan.rank(), ranking.size(),
                score(plan.score())));
        double asked = 0;
        double agreed = 0;
        for (Deal deal : planDeals) {
            String negotiation = deal.agreedPrice < deal.askedPrice
                    ? "agreed " + money(deal.agreedPrice) + " EUR after " + deal.offers + " offer(s)"
                    : deal.offers == 0 ? "fixed price, not negotiated" : "agreed at the asked price";
            sb.append(String.format("  %-9s %s  (%s)%n            asked %s EUR, %s%n", deal.part.label(),
                    deal.fields.get("desc"), deal.seller(), money(deal.askedPrice), negotiation));
            asked += deal.askedPrice;
            agreed += deal.agreedPrice;
        }
        sb.append(String.format(Locale.ROOT, "  Total: %s EUR agreed (asked %s EUR, saved %s EUR = %.1f%%)",
                money(agreed), money(asked), money(asked - agreed), 100 * (asked - agreed) / asked));
        if (trip.negotiationEnabled()) {
            sb.append(System.lineSeparator()).append("  Buyer strategy: ")
                    .append(ConcessionStrategy.forPriority(trip.priority()))
                    .append(" (priority ").append(trip.priority()).append(')');
        }
        return sb + notesText();
    }

    private String notesText() {
        if (notes.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(System.lineSeparator()).append("Plans dropped before:");
        notes.forEach(n -> sb.append(System.lineSeparator()).append("  - ").append(n));
        return sb.toString();
    }

    private void log(String text) {
        System.out.println("[" + myAgent.getLocalName() + "] " + requestId + ": " + text);
    }

    private static String key(TripPart part, String seller) {
        return part.key() + "/" + seller;
    }

    private static String money(double eur) {
        return MessageFields.money(eur);
    }

    private static String score(double score) {
        return String.format(Locale.ROOT, "%.2f", score);
    }
}
