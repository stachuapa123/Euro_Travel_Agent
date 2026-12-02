package travelplanner.agents;

import jade.core.AID;
import jade.core.Agent;
import jade.core.behaviours.CyclicBehaviour;
import jade.domain.DFService;
import jade.domain.FIPAAgentManagement.DFAgentDescription;
import jade.domain.FIPAAgentManagement.ServiceDescription;
import jade.domain.FIPAException;
import jade.lang.acl.ACLMessage;
import travelplanner.model.MessageFields;
import travelplanner.model.TripPart;
import travelplanner.model.TripRequest;
import travelplanner.model.TripRequestCsv;

import java.util.ArrayList;
import java.util.Comparator;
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
 *   Planner --REQUEST(trip + proposals)--> Recommender --INFORM(chosen per part + ranking)--> Planner
 *   Planner --ACCEPT_PROPOSAL--> chosen, --REJECT_PROPOSAL--> others
 *   chosen --INFORM--> Planner --INFORM(final plan)--> User
 * No negotiation or timeouts yet.
 */
public class PlannerAgent extends Agent {

    /** Progress of one trip request. */
    private static class Job {
        ACLMessage userRequest;
        TripRequest trip;
        int waitingFor;                                  // answers still expected
        List<ACLMessage> proposals = new ArrayList<>();
        List<ACLMessage> accepted = new ArrayList<>();
        String ranking = "";                             // the Recommender's ranking, as text
    }

    /** Jobs by request_id. */
    private final Map<String, Job> jobs = new HashMap<>();

    @Override
    protected void setup() {
        addBehaviour(new CyclicBehaviour(this) {
            @Override
            public void action() {
                ACLMessage msg = receive();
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
                } else {
                    onConfirmation(msg);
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
            send(userReply);
            return;
        }
        List<AID> transport = find("transport");
        List<AID> accommodation = find("accommodation");
        if (transport.isEmpty() || accommodation.isEmpty()) {
            userReply.setPerformative(ACLMessage.FAILURE);
            userReply.setContent("A round trip needs transport and accommodation providers, found "
                    + transport.size() + " transport and " + accommodation.size() + " accommodation in the DF");
            send(userReply);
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
        send(userReply);
    }

    private void sendCfp(List<AID> providers, TripRequest trip, TripPart part, String content) {
        ACLMessage cfp = new ACLMessage(ACLMessage.CFP);
        providers.forEach(cfp::addReceiver);
        cfp.setConversationId(trip.requestId() + "/" + part.key());
        cfp.setContent(content);
        send(cfp);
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
        send(request);
    }

    // 3. Accept the recommended offer of each part, reject the rest
    private void onRecommendation(ACLMessage msg) {
        Job job = jobs.get(msg.getConversationId());
        if (job == null) {
            return;
        }
        // First line: part key -> provider name; the rest: the ranking, shown to the user with the plan
        String[] answer = msg.getContent().split("\n", 2);
        Map<String, String> chosen = MessageFields.read(answer[0]);
        job.ranking = answer.length > 1 ? answer[1] : "";
        for (ACLMessage p : job.proposals) {
            ACLMessage reply = p.createReply();
            if (p.getSender().getLocalName().equals(chosen.get(partOf(p).key()))) {
                reply.setPerformative(ACLMessage.ACCEPT_PROPOSAL);
                job.accepted.add(p);
            } else {
                reply.setPerformative(ACLMessage.REJECT_PROPOSAL);
            }
            send(reply);
        }
        job.waitingFor = job.accepted.size();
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

    // 4. When every accepted provider confirmed, send the plan to the user
    private void onConfirmation(ACLMessage msg) {
        String requestId = requestIdOf(msg);
        Job job = jobs.get(requestId);
        if (job == null || --job.waitingFor > 0) {
            return;
        }
        job.accepted.sort(Comparator.comparing(PlannerAgent::partOf));
        StringBuilder plan = new StringBuilder("Selected plan:\n");
        double total = 0;
        for (ACLMessage p : job.accepted) {
            Map<String, String> f = MessageFields.read(p.getContent());
            plan.append(String.format("  %-9s %-30s %8s EUR  (%s)%n", partOf(p).label(), f.get("desc"), f.get("price"),
                    p.getSender().getLocalName()));
            total += MessageFields.number(f, "price");
        }
        plan.append("  Total: ").append(MessageFields.money(total)).append(" EUR");
        if (!job.ranking.isEmpty()) {
            plan.append("\n\n").append(job.ranking);
        }
        finish(requestId, ACLMessage.INFORM, plan.toString());
    }

    private void finish(String requestId, int performative, String content) {
        Job job = jobs.remove(requestId);
        ACLMessage reply = job.userRequest.createReply();
        reply.setPerformative(performative);
        reply.setContent(content);
        send(reply);
    }

    /** Releases the providers' open offers. */
    private void rejectAll(List<ACLMessage> proposals) {
        for (ACLMessage p : proposals) {
            ACLMessage reply = p.createReply();
            reply.setPerformative(ACLMessage.REJECT_PROPOSAL);
            send(reply);
        }
    }

    /** "R0001" from a provider message with conversation-id "R0001/out". */
    private static String requestIdOf(ACLMessage msg) {
        String id = msg.getConversationId();
        int slash = id == null ? -1 : id.lastIndexOf('/');
        return slash < 0 ? id : id.substring(0, slash);
    }

    /** The trip part of a provider message, from its conversation-id. */
    private static TripPart partOf(ACLMessage msg) {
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
