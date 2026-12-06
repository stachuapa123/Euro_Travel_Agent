package travelplanner.agents;

import jade.core.Agent;
import jade.core.behaviours.Behaviour;
import jade.lang.acl.ACLMessage;
import jade.lang.acl.MessageTemplate;
import travelplanner.model.MessageFields;
import travelplanner.negotiation.BuyerStrategy;
import travelplanner.negotiation.Move;
import travelplanner.negotiation.NegotiationProtocol;

/**
 * The Planner's (buyer's) side of the price negotiation for one part of a plan with one seller:
 * bilateral negotiation by alternating offers, using the message sequence PROPOSE, REJECT-PROPOSAL
 * with a counter-offer, PROPOSE, ACCEPT-PROPOSAL:
 *
 *   Planner --PROPOSE(price, round)--> seller
 *   seller --ACCEPT_PROPOSAL(price)-->  deal at the buyer's offer (any other price fails), the behaviour ends
 *   seller --REJECT_PROPOSAL(counter)--> BuyerStrategy.decide: accept the counter (propose exactly it),
 *                                        counter with the next offer, or withdraw
 *   seller --REFUSE-->                   the seller withdraws, the behaviour ends
 *
 * The negotiation ends on agreement, at the buyer's deadline (BuyerStrategy.DEADLINE_ROUNDS), when either
 * side withdraws, or when the seller does not answer within REPLY_TIMEOUT_MS.
 *
 * A generic Behaviour whose step field is the state. It never waits
 * with Thread.sleep: when no reply is there yet it calls block(ms), so the other behaviours of the Planner,
 * including the negotiations of the other two parts, keep running (cooperative scheduling).
 * receive(template) takes only this negotiation's replies: same protocol, same conversation-id (the trip
 * part) and same sender.
 */
class PartNegotiationBehaviour extends Behaviour {

    /** How long to wait for each answer of the seller. */
    static final long REPLY_TIMEOUT_MS = 5000;

    private enum Step { SEND_OFFER, WAIT_ANSWER, DONE }

    private final PlanNegotiationBehaviour.Deal deal;
    private final BuyerStrategy strategy; // null: no negotiation, the asked price is the deal
    private final MessageTemplate template;

    private Step step = Step.SEND_OFFER;
    private int round;
    private double offer;
    private long deadline;

    PartNegotiationBehaviour(Agent agent, PlanNegotiationBehaviour.Deal deal, BuyerStrategy strategy) {
        super(agent);
        this.deal = deal;
        this.strategy = strategy;
        this.template = MessageTemplate.and(MessageTemplate.MatchProtocol(NegotiationProtocol.PROTOCOL),
                MessageTemplate.and(MessageTemplate.MatchConversationId(deal.conversationId()),
                        MessageTemplate.MatchSender(deal.proposal.getSender())));
    }

    @Override
    public void onStart() {
        if (strategy == null) {
            // negotiation switched off by the user, or the offer is not negotiable: take the asked price
            deal.agreedPrice = deal.askedPrice;
            step = Step.DONE;
            log("no negotiation, asked price " + money(deal.askedPrice) + " EUR");
            return;
        }
        offer = strategy.offerAt(0);
        // printed only here, never sent: the limit is the buyer's private reservation value
        log(strategy.strategy() + " buyer: asked " + money(deal.askedPrice) + " EUR, opening offer "
                + money(offer) + " EUR, private limit " + money(strategy.reservationValue()) + " EUR");
    }

    @Override
    public void action() {
        switch (step) {
            case SEND_OFFER -> sendOffer();
            case WAIT_ANSWER -> waitForAnswer();
            case DONE -> { }
        }
    }

    @Override
    public boolean done() {
        return step == Step.DONE;
    }

    private void sendOffer() {
        ACLMessage propose = deal.proposal.createReply(); // to the seller, same conversation-id
        propose.setPerformative(ACLMessage.PROPOSE);
        propose.setProtocol(NegotiationProtocol.PROTOCOL);
        propose.setContent(NegotiationProtocol.offer(offer, round));
        MessageLog.send(myAgent, propose);
        deadline = System.currentTimeMillis() + REPLY_TIMEOUT_MS;
        step = Step.WAIT_ANSWER;
    }

    private void waitForAnswer() {
        ACLMessage answer = myAgent.receive(template);
        if (answer == null) {
            long left = deadline - System.currentTimeMillis();
            if (left <= 0) {
                fail("no answer within " + REPLY_TIMEOUT_MS / 1000 + " s");
            } else {
                block(left); // wakes up on the next message or when the time is up
            }
            return;
        }
        try {
            onAnswer(answer);
        } catch (IllegalArgumentException e) {
            fail("unreadable answer: " + e.getMessage());
        }
    }

    private void onAnswer(ACLMessage answer) {
        switch (answer.getPerformative()) {
            case ACLMessage.ACCEPT_PROPOSAL -> {
                // the seller accepts the buyer's offer, so the deal is that offer, which never exceeds the
                // reservation value; a different price in the answer is not a deal
                double accepted = NegotiationProtocol.priceOf(answer.getContent());
                if (Math.abs(accepted - offer) > 0.005) {
                    fail("the seller accepted " + money(accepted) + " EUR, but the offer was " + money(offer) + " EUR");
                    return;
                }
                deal.agreedPrice = offer;
                deal.offers = round + 1;
                step = Step.DONE;
                log("agreed at " + money(deal.agreedPrice) + " EUR after " + deal.offers + " offer(s)");
            }
            case ACLMessage.REJECT_PROPOSAL -> {
                double counter = NegotiationProtocol.priceOf(answer.getContent());
                Move move = strategy.decide(counter, round);
                switch (move.kind()) {
                    case ACCEPT -> {
                        // accepting the counter-offer = proposing exactly that price; the seller then accepts it
                        log("counter " + money(counter) + " EUR is acceptable, accepting it");
                        nextOffer(move.price());
                    }
                    case COUNTER -> nextOffer(move.price());
                    case WITHDRAW -> fail("the seller's last price " + money(counter)
                            + " EUR is above the buyer's limit after " + (round + 1) + " offer(s)");
                }
            }
            case ACLMessage.REFUSE -> fail("the seller withdrew: " + answer.getContent());
            default -> fail("unexpected answer " + ACLMessage.getPerformative(answer.getPerformative()));
        }
    }

    private void nextOffer(double price) {
        round++;
        offer = price;
        step = Step.SEND_OFFER;
    }

    private void fail(String reason) {
        deal.failure = reason;
        deal.offers = round + 1;
        step = Step.DONE;
        log("no deal: " + reason);
    }

    private void log(String text) {
        System.out.println("[" + myAgent.getLocalName() + "] " + deal.conversationId() + " with " + deal.seller()
                + ": " + text);
    }

    private static String money(double eur) {
        return MessageFields.money(eur);
    }
}
