package travelplanner.agents;

import jade.core.Agent;
import jade.core.behaviours.CyclicBehaviour;
import jade.domain.DFService;
import jade.domain.FIPAAgentManagement.DFAgentDescription;
import jade.domain.FIPAAgentManagement.ServiceDescription;
import jade.domain.FIPAException;
import jade.lang.acl.ACLMessage;
import travelplanner.model.MessageFields;

import java.util.Map;

/**
 * Placeholder recommender: picks the cheapest transport and the cheapest accommodation.
 * REQUEST content: one proposal per line, "agent=name;" followed by the provider's PROPOSE fields
 *                  (key=value, see MessageFields and ProviderAgent)
 * INFORM content:  "transportAgentName;accommodationAgentName"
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
                String bestTransport = "", bestHotel = "";
                double transportPrice = Double.MAX_VALUE, hotelPrice = Double.MAX_VALUE;
                for (String line : msg.getContent().split("\n")) {
                    Map<String, String> f = MessageFields.read(line);
                    String type = f.get("type");
                    double price = MessageFields.number(f, "price");
                    if ("transport".equals(type) && price < transportPrice) {
                        transportPrice = price;
                        bestTransport = f.get("agent");
                    } else if ("accommodation".equals(type) && price < hotelPrice) {
                        hotelPrice = price;
                        bestHotel = f.get("agent");
                    }
                }
                ACLMessage reply = msg.createReply();
                reply.setPerformative(ACLMessage.INFORM);
                reply.setContent(bestTransport + ";" + bestHotel);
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
}