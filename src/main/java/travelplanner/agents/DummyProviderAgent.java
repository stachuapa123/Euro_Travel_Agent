package travelplanner.agents;

import jade.core.Agent;
import jade.core.behaviours.CyclicBehaviour;
import jade.domain.DFService;
import jade.domain.FIPAAgentManagement.DFAgentDescription;
import jade.domain.FIPAAgentManagement.ServiceDescription;
import jade.domain.FIPAException;
import jade.lang.acl.ACLMessage;
import travelplanner.model.MessageFields;
import travelplanner.negotiation.NegotiationProtocol;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Placeholder Transport / Accommodation agent: always offers the same thing at a fixed price.
 * Arguments (from config): service type, price in EUR, description, and optionally failBooking. Example:
 *   transport1:travelplanner.agents.DummyProviderAgent(transport,120,Train 4h 30min)
 *
 * PROPOSE content: type=...;price=...;desc=... (key=value, see MessageFields), plus fixed values
 * for the fields the Recommender scores (duration, changes, comfort / stars, rating, distance, breakfast)
 *
 * Negotiation (see NegotiationProtocol): it never lowers its price, so every buyer offer below it gets
 * REJECT_PROPOSAL with the same price. ACCEPT_PROPOSAL is confirmed with INFORM, or answered with FAILURE
 * when failBooking is given: a way to see the Planner's rollback (CANCEL) and fallback to the next plan.
 */
public class DummyProviderAgent extends Agent {

    @Override
    protected void setup() {
        Object[] args = getArguments(); // [0] is the config, then the values from config.properties
        String type = (String) args[1];
        double fixedPrice = Double.parseDouble((String) args[2]);
        boolean failBooking = args.length > 4 && "failBooking".equalsIgnoreCase(((String) args[4]).trim());
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("type", type);
        fields.put("price", (String) args[2]);
        if (type.equals("transport")) {
            fields.put("durationMin", "270");
            fields.put("transfers", "0");
            fields.put("comfort", "3");
        } else {
            fields.put("stars", "3");
            fields.put("rating", "7.5");
            fields.put("distanceKm", "2");
            fields.put("breakfast", "no");
        }
        fields.put("desc", (String) args[3]);
        String offer = MessageFields.write(fields);

        // Register in the yellow pages so the Planner can find us
        DFAgentDescription dfd = new DFAgentDescription();
        dfd.setName(getAID());
        ServiceDescription sd = new ServiceDescription();
        sd.setType(type);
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
                ACLMessage reply = msg.createReply();
                switch (msg.getPerformative()) {
                    case ACLMessage.CFP -> {
                        reply.setPerformative(ACLMessage.PROPOSE);
                        reply.setContent(offer);
                    }
                    case ACLMessage.PROPOSE -> {
                        double offered = NegotiationProtocol.priceOf(msg.getContent());
                        if (offered >= fixedPrice) {
                            reply.setPerformative(ACLMessage.ACCEPT_PROPOSAL);
                            reply.setContent(NegotiationProtocol.price(offered));
                        } else {
                            reply.setPerformative(ACLMessage.REJECT_PROPOSAL);
                            reply.setContent(NegotiationProtocol.offer(fixedPrice,
                                    NegotiationProtocol.roundOf(msg.getContent())));
                        }
                    }
                    case ACLMessage.ACCEPT_PROPOSAL -> {
                        reply.setPerformative(failBooking ? ACLMessage.FAILURE : ACLMessage.INFORM);
                        reply.setContent(failBooking ? "fully booked" : "Booking confirmed");
                    }
                    case ACLMessage.CANCEL -> {
                        reply.setPerformative(ACLMessage.INFORM);
                        reply.setContent("Booking cancelled");
                    }
                    default -> {
                        return; // REJECT_PROPOSAL or anything else: nothing to do
                    }
                }
                MessageLog.send(myAgent, reply);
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