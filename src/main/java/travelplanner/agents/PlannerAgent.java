package travelplanner.agents;

import jade.core.AID;
import jade.core.Agent;
import jade.core.behaviours.CyclicBehaviour;
import jade.domain.DFService;
import jade.domain.FIPAAgentManagement.DFAgentDescription;
import jade.domain.FIPAAgentManagement.ServiceDescription;
import jade.domain.FIPAException;
import jade.lang.acl.ACLMessage;
import jade.lang.acl.MessageTemplate;
import travelplanner.model.TripPart;
import travelplanner.model.TripRequest;
import travelplanner.model.TripRequestCsv;
import travelplanner.negotiation.NegotiationProtocol;
import travelplanner.negotiation.RankedPlan;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Simple Planner. Each trip request is a round trip of three parts (see TripPart): the outbound
 * trip, the return trip and the stay. Every part has its own conversation-id, request_id + "/" + part
 * (e.g. R0001/out, R0001/ret, R0001/stay), so a transport provider keeps one offer per leg.
 *
 *   User --REQUEST--> Planner --AGREE--> User
 *   Planner --CFP(trip)--> transport providers found in the DF                   (R0001/out)
 *   Planner --CFP(trip, origin and destination swapped)--> transport providers   (R0001/ret)
 *   Planner --CFP(trip)--> accommodation providers found in the DF               (R0001/stay)
 *   providers --PROPOSE/REFUSE--> Planner
 *   a part got no PROPOSE: Planner --REJECT_PROPOSAL--> all proposers, --FAILURE--> User
 *   Planner --REQUEST(trip + proposals)--> Recommender --INFORM(ranked plans + ranking text)--> Planner
 *   buyer side, PlanNegotiationBehaviour, for the ranked plans in order:
 *     the three parts negotiated in parallel (PROPOSE <-> REJECT_PROPOSAL/ACCEPT_PROPOSAL, see NegotiationProtocol)
 *     all agreed: Planner --ACCEPT_PROPOSAL(agreed price)--> sellers --INFORM/FAILURE--> Planner
 *     a part fails: CANCEL what was booked, try the next plan
 *   Planner --REJECT_PROPOSAL--> every offer not booked, --INFORM(final plan) or FAILURE--> User
 * No timeouts yet while collecting the CFP answers.
 */
public class PlannerAgent extends Agent {

    /** Progress of one trip request. */
    private static class Job {
        ACLMessage userRequest;
        TripRequest trip;
        int waitingFor;                                  // CFP answers still expected
        List<ACLMessage> proposals = new ArrayList<>();
        String ranking = "";                             // the Recommender's ranking, as text
    }

    /** Jobs by request_id. */
    private final Map<String, Job> jobs = new HashMap<>();

    /**
     * Everything except the negotiation messages, which belong to the negotiation behaviours
     * (the protocol parameter tells the conversations apart).
     */
    private static final MessageTemplate NOT_NEGOTIATION =
            MessageTemplate.not(MessageTemplate.MatchProtocol(NegotiationProtocol.PROTOCOL));

    @Override
    protected void setup() {
        addBehaviour(new CyclicBehaviour(this) {
            @Override
            public void action() {
                ACLMessage msg = receive(NOT_NEGOTIATION);
                if (msg == null) {
                    block();
                    return;
                }
                try {
                    onMessage(msg);
                } catch (RuntimeException e) {
                    // an uncaught exception would stop the whole agent, so only this request fails
                    onBadMessage(msg, e);
                }
            }
        });
    }

    private void onMessage(ACLMessage msg) {
        switch (msg.getPerformative()) {
            case ACLMessage.REQUEST -> startJob(msg);
            case ACLMessage.PROPOSE, ACLMessage.REFUSE -> onProviderAnswer(msg);
            case ACLMessage.INFORM -> {
                if (fromRecommender(msg)) {
                    onRecommendation(msg);
                }
            }
            case ACLMessage.FAILURE -> {
                if (fromRecommender(msg)) {
                    onRecommendationFailure(msg);
                }
            }
            default -> { }
        }
    }

    // 1. User request -> CFP for each part to the providers of that part
    private void startJob(ACLMessage msg) {
        ACLMessage userReply = msg.createReply();
        TripRequest trip;
        try {
            trip = TripRequestCsv.fromMessageContent(msg.getContent());
        } catch (IllegalArgumentException e) {
            userReply.setPerformative(ACLMessage.NOT_UNDERSTOOD);
            userReply.setContent(e.getMessage());
            MessageLog.send(this, userReply);
            return;
        }
        List<AID> transport = find("transport");
        List<AID> accommodation = find("accommodation");
        // the DF search itself is JADE's own request to the df agent, so it is not in the message trace
        System.out.println("[" + getLocalName() + "] " + trip.requestId() + ": DF search found transport "
                + names(transport) + ", accommodation " + names(accommodation));
        if (transport.isEmpty() || accommodation.isEmpty()) {
            userReply.setPerformative(ACLMessage.FAILURE);
            userReply.setContent("A round trip needs transport and accommodation providers, found "
                    + transport.size() + " transport and " + accommodation.size() + " accommodation in the DF");
            MessageLog.send(this, userReply);
            return;
        }

        sendCfp(transport, trip, TripPart.OUTBOUND, TripRequestCsv.toMessageContent(trip));
        sendCfp(transport, trip, TripPart.RETURN, TripRequestCsv.toMessageContent(trip.returnLeg()));
        sendCfp(accommodation, trip, TripPart.STAY, TripRequestCsv.toMessageContent(trip));

        Job job = new Job();
        job.userRequest = msg;
        job.trip = trip;
        job.waitingFor = 2 * transport.size() + accommodation.size();
        jobs.put(trip.requestId(), job);

        userReply.setPerformative(ACLMessage.AGREE);
        userReply.setContent("sent CFP to " + transport.size() + " transport providers (outbound and return) and "
                + accommodation.size() + " accommodation providers");
        MessageLog.send(this, userReply);
    }

    private void sendCfp(List<AID> providers, TripRequest trip, TripPart part, String content) {
        ACLMessage cfp = new ACLMessage(ACLMessage.CFP);
        providers.forEach(cfp::addReceiver);
        cfp.setConversationId(trip.requestId() + "/" + part.key());
        cfp.setContent(content);
        MessageLog.send(this, cfp);
    }

    // 2. Collect proposals; when all have answered and every part has an offer, ask the recommender
    private void onProviderAnswer(ACLMessage msg) {
        String requestId = requestIdOf(msg);
        Job job = jobs.get(requestId);
        if (job == null) {
            return;
        }
        partOf(msg); // throws on an unknown part, so the request fails because of the right message
        if (msg.getPerformative() == ACLMessage.PROPOSE) {
            job.proposals.add(msg);
        }
        if (--job.waitingFor > 0) {
            return;
        }
        List<String> missing = new ArrayList<>();
        for (TripPart part : TripPart.values()) {
            if (job.proposals.stream().noneMatch(p -> partOf(p) == part)) {
                missing.add(describe(part, job.trip));
            }
        }
        if (!missing.isEmpty()) {
            rejectAll(job.proposals);
            finish(requestId, ACLMessage.FAILURE, "No offer for: " + String.join(", ", missing));
            return;
        }
        // The trip (for the user's priority and limits), then one proposal per line:
        // the provider's name and the part, then its PROPOSE fields
        StringBuilder content = new StringBuilder(TripRequestCsv.toMessageContent(job.trip)).append('\n');
        for (ACLMessage p : job.proposals) {
            content.append("agent=").append(p.getSender().getLocalName())
                    .append(";part=").append(partOf(p).key()).append(';')
                    .append(p.getContent()).append('\n');
        }
        ACLMessage request = new ACLMessage(ACLMessage.REQUEST);
        request.addReceiver(recommender());
        request.setConversationId(requestId);
        request.setContent(content.toString().trim());
        MessageLog.send(this, request);
    }

    // 3. Negotiate the ranked plans, best first (buyer side, see PlanNegotiationBehaviour)
    private void onRecommendation(ACLMessage msg) {
        Job job = jobs.get(msg.getConversationId());
        if (job == null) {
            return;
        }
        // One "rank=...;out=...;ret=...;stay=...;score=..." line per plan, then the ranking as text
        List<RankedPlan> ranked = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        for (String line : msg.getContent().split("\n")) {
            if (RankedPlan.isPlanLine(line)) {
                ranked.add(RankedPlan.parse(line));
            } else {
                text.append(line).append('\n');
            }
        }
        job.ranking = text.toString().trim();
        addBehaviour(new PlanNegotiationBehaviour(this, msg.getConversationId(), job.trip, job.proposals, ranked));
    }

    // 4. The negotiation ended: the booked plan or the reason it failed, with the ranking, to the user
    void onNegotiationDone(String requestId, boolean success, String text) {
        Job job = jobs.get(requestId);
        if (job == null) {
            return;
        }
        String content = job.ranking.isEmpty() ? text : text + "\n\n" + job.ranking;
        finish(requestId, success ? ACLMessage.INFORM : ACLMessage.FAILURE, content);
    }

    private void onRecommendationFailure(ACLMessage msg) {
        Job job = jobs.get(msg.getConversationId());
        if (job == null) {
            return;
        }
        rejectAll(job.proposals);
        finish(msg.getConversationId(), ACLMessage.FAILURE, "No plan recommended: " + msg.getContent());
    }

    /** A message that cannot be read: its request fails, the other requests go on. */
    private void onBadMessage(ACLMessage msg, RuntimeException e) {
        String sender = msg.getSender().getLocalName();
        System.err.println("[" + getLocalName() + "] bad message from " + sender + ": " + e);
        String requestId = requestIdOf(msg);
        Job job = jobs.get(requestId);
        if (job != null) {
            rejectAll(job.proposals);
            finish(requestId, ACLMessage.FAILURE, "Could not read the answer of " + sender);
        }
    }

    private void finish(String requestId, int performative, String content) {
        Job job = jobs.remove(requestId);
        if (job == null) {
            return; // already finished, e.g. after an unreadable message
        }
        ACLMessage reply = job.userRequest.createReply();
        reply.setPerformative(performative);
        reply.setContent(content);
        MessageLog.send(this, reply);
    }

    /** Releases the providers' open offers. */
    private void rejectAll(List<ACLMessage> proposals) {
        for (ACLMessage p : proposals) {
            ACLMessage reply = p.createReply();
            reply.setPerformative(ACLMessage.REJECT_PROPOSAL);
            MessageLog.send(this, reply);
        }
    }

    /** "R0001" from a provider message with conversation-id "R0001/out". */
    static String requestIdOf(ACLMessage msg) {
        String id = msg.getConversationId();
        int slash = id == null ? -1 : id.lastIndexOf('/');
        return slash < 0 ? id : id.substring(0, slash);
    }

    /** The trip part of a provider message, from its conversation-id. */
    static TripPart partOf(ACLMessage msg) {
        String id = msg.getConversationId();
        return TripPart.fromKey(id.substring(id.lastIndexOf('/') + 1));
    }

    private static String describe(TripPart part, TripRequest trip) {
        return switch (part) {
            case OUTBOUND -> "outbound trip " + trip.origin() + "-" + trip.destination();
            case RETURN -> "return trip " + trip.destination() + "-" + trip.origin();
            case STAY -> "stay in " + trip.destination();
        };
    }

    private static List<String> names(List<AID> agents) {
        return agents.stream().map(AID::getLocalName).toList();
    }

    private boolean fromRecommender(ACLMessage msg) {
        return msg.getSender().getLocalName().equals(recommender().getLocalName());
    }

    private AID recommender() {
        List<AID> found = find("recommendation");
        return found.isEmpty() ? new AID("recommender", AID.ISLOCALNAME) : found.get(0);
    }

    /** Yellow-pages search: all agents offering a service of the given type. */
    private List<AID> find(String type) {
        DFAgentDescription template = new DFAgentDescription();
        ServiceDescription sd = new ServiceDescription();
        sd.setType(type);
        template.addServices(sd);
        List<AID> result = new ArrayList<>();
        try {
            for (DFAgentDescription d : DFService.search(this, template)) {
                result.add(d.getName());
            }
        } catch (FIPAException e) {
            e.printStackTrace();
        }
        return result;
    }
}
