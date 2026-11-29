package travelplanner.agents;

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
import travelplanner.recommendation.LegOffer;
import travelplanner.recommendation.Plan;
import travelplanner.recommendation.PlanScorer;
import travelplanner.recommendation.ScoredPlan;
import travelplanner.recommendation.StayOffer;
import travelplanner.recommendation.Weights;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Recommender: combines the offers into round-trip plans (outbound x return x stay), scores every
 * plan with PlanScorer using weights from the user's priority, and answers with the best plan and
 * a ranking of the top plans with their score breakdown.
 *
 * REQUEST content: the trip request CSV (header + row, see TripRequestCsv), then one proposal per line:
 *                  "agent=name;part=out|ret|stay;" followed by the provider's PROPOSE fields
 * INFORM content:  first line, the chosen provider per part, e.g. "out=transport1;ret=transport3;stay=hotel1";
 *                  then the ranking as readable text
 * FAILURE content: the reason, when a part has no offer or the request cannot be read
 */
public class RecommendationAgent extends Agent {

    /** How many plans the ranking shows. */
    private static final int SHOWN_PLANS = 3;

    @Override
    protected void setup() {
        DFAgentDescription dfd = new DFAgentDescription();
        dfd.setName(getAID());
        ServiceDescription sd = new ServiceDescription();
        sd.setType("recommendation");
        sd.setName(getLocalName());
        dfd.addServices(sd);
        try {
            DFService.register(this, dfd);
        } catch (FIPAException e) {
            e.printStackTrace();
        }

        addBehaviour(new CyclicBehaviour(this) {
            @Override
            public void action() {
                ACLMessage msg = receive();
                if (msg == null) {
                    block();
                    return;
                }
                if (msg.getPerformative() != ACLMessage.REQUEST) {
                    return;
                }
                ACLMessage reply = msg.createReply();
                try {
                    reply.setContent(recommend(msg.getContent()));
                    reply.setPerformative(ACLMessage.INFORM);
                } catch (IllegalArgumentException e) {
                    reply.setContent(e.getMessage());
                    reply.setPerformative(ACLMessage.FAILURE);
                }
                send(reply);
            }
        });
    }

    @Override
    protected void takeDown() {
        try {
            DFService.deregister(this);
        } catch (FIPAException e) {
            // platform is shutting down
        }
    }

    /** Reads the request, ranks all plans and builds the INFORM content. */
    private String recommend(String content) {
        List<String> lines = content.lines().filter(l -> !l.isBlank()).toList();
        if (lines.size() < 2) {
            throw new IllegalArgumentException("expected the trip request followed by the offers");
        }
        TripRequest trip = TripRequestCsv.fromMessageContent(lines.get(0) + "\n" + lines.get(1));

        List<LegOffer> outbound = new ArrayList<>();
        List<LegOffer> ret = new ArrayList<>();
        List<StayOffer> stays = new ArrayList<>();
        for (String line : lines.subList(2, lines.size())) {
            Map<String, String> f = MessageFields.read(line);
            switch (TripPart.fromKey(MessageFields.get(f, "part"))) {
                case OUTBOUND -> outbound.add(LegOffer.fromFields(f));
                case RETURN -> ret.add(LegOffer.fromFields(f));
                case STAY -> stays.add(StayOffer.fromFields(f));
            }
        }
        requireOffers(TripPart.OUTBOUND, outbound);
        requireOffers(TripPart.RETURN, ret);
        requireOffers(TripPart.STAY, stays);

        PlanScorer scorer = new PlanScorer(trip);
        List<ScoredPlan> ranking = scorer.rank(Plan.allCombinations(outbound, ret, stays));
        Plan best = ranking.get(0).plan();

        Map<String, String> chosen = new LinkedHashMap<>();
        chosen.put(TripPart.OUTBOUND.key(), best.outbound().agent());
        chosen.put(TripPart.RETURN.key(), best.ret().agent());
        chosen.put(TripPart.STAY.key(), best.stay().agent());

        StringBuilder out = new StringBuilder(MessageFields.write(chosen)).append('\n');
        Weights w = scorer.weights();
        out.append(String.format(Locale.ROOT,
                "Ranking of %d plan(s) for priority %s (weights: price %.2f, time %.2f, comfort %.2f; budget %s EUR):",
                ranking.size(), trip.priority(), w.price(), w.time(), w.comfort(),
                MessageFields.money(scorer.budget())));
        for (int i = 0; i < Math.min(SHOWN_PLANS, ranking.size()); i++) {
            out.append('\n').append(ranking.get(i).describe(i + 1));
        }
        System.out.println("[" + getLocalName() + "] ranked " + ranking.size() + " plan(s) for " + trip.requestId()
                + ", best score " + String.format(Locale.ROOT, "%.2f", ranking.get(0).total()));
        return out.toString();
    }

    private static void requireOffers(TripPart part, List<?> offers) {
        if (offers.isEmpty()) {
            throw new IllegalArgumentException("no offer for the " + part.label() + " part");
        }
    }
}
