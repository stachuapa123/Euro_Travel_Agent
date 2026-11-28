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

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Placeholder recommender: picks the cheapest offer for each part of the round trip
 * (outbound, return, stay; see TripPart).
 * REQUEST content: one proposal per line, "agent=name;part=out|ret|stay;" followed by the provider's
 *                  PROPOSE fields (key=value, see MessageFields and ProviderAgent)
 * INFORM content:  chosen provider per part, e.g. "out=transport1;ret=transport3;stay=hotel1"
 * FAILURE content: the reason, when a part has no offer or the request cannot be read
 */
public class RecommendationAgent extends Agent {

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
                    reply.setContent(MessageFields.write(cheapestPerPart(msg.getContent())));
                    reply.setPerformative(ACLMessage.INFORM);
                } catch (IllegalArgumentException e) {
                    reply.setContent(e.getMessage());
                    reply.setPerformative(ACLMessage.FAILURE);
                }
                send(reply);
            }
        });
    }

    /** Part key -> name of the provider with the cheapest offer for that part, for every part. */
    private static Map<String, String> cheapestPerPart(String content) {
        Map<String, String> chosen = new LinkedHashMap<>();
        Map<String, Double> lowest = new HashMap<>();
        for (String line : content.split("\n")) {
            Map<String, String> f = MessageFields.read(line);
            String part = TripPart.fromKey(MessageFields.get(f, "part")).key();
            double price = MessageFields.number(f, "price");
            if (price < lowest.getOrDefault(part, Double.MAX_VALUE)) {
                lowest.put(part, price);
                chosen.put(part, MessageFields.get(f, "agent"));
            }
        }
        Map<String, String> ordered = new LinkedHashMap<>();
        for (TripPart part : TripPart.values()) {
            String agent = chosen.get(part.key());
            if (agent == null) {
                throw new IllegalArgumentException("no offer for the " + part.label() + " part");
            }
            ordered.put(part.key(), agent);
        }
        return ordered;
    }

    @Override
    protected void takeDown() {
        try {
            DFService.deregister(this);
        } catch (FIPAException e) {
            // platform is shutting down
        }
    }
}