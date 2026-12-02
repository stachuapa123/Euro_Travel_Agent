package travelplanner.agents;

import jade.core.Agent;
import jade.core.behaviours.CyclicBehaviour;
import jade.domain.DFService;
import jade.domain.FIPAAgentManagement.DFAgentDescription;
import jade.domain.FIPAAgentManagement.ServiceDescription;
import jade.domain.FIPAException;
import jade.lang.acl.ACLMessage;
import travelplanner.model.MessageFields;
import travelplanner.model.TripRequest;
import travelplanner.model.TripRequestCsv;

import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Common part of the Transport and Accommodation agents: DF registration and the seller side
 * of the CFP protocol. Subclasses only load their data and pick an offer for a request.
 *
 * Protocol (conversation-id = request_id + "/" + trip part, e.g. R0001/out, see TripPart):
 *   Planner --CFP(trip request CSV, see TripRequestCsv)--> provider
 *   provider --PROPOSE(offer fields, see below)--> Planner              when something matches
 *   provider --REFUSE(reason)--> Planner                              when nothing matches or the CFP is unreadable
 *   Planner --ACCEPT_PROPOSAL--> provider --INFORM("Booking confirmed: description")--> Planner
 *                                         --FAILURE(reason)--> Planner  when no offer is open for that request
 *   Planner --REJECT_PROPOSAL--> provider (the open offer is dropped, no reply)
 *
 * Every CFP gets exactly one reply, because the Planner counts the answers it is still waiting for.
 *
 * PROPOSE content is key=value pairs (see MessageFields): always type (transport/accommodation),
 * price (total EUR) and desc (one-line text, last), plus the facts the subclass adds, e.g.
 *   type=transport;price=72.84;offerId=T0123;mode=TRAIN;...;durationMin=168;transfers=0;comfort=3.8;desc=...
 *
 * Arguments (from config): optional filters after the config, e.g. operator names or accommodation
 * types; no filters means the whole dataset.
 */
public abstract class ProviderAgent extends Agent {

    /** What a provider offers for one request: total price, one-line description and the facts to compare by. */
    protected record Offer(double priceEur, String description, Map<String, String> fields) {
        protected Offer {
            description = description.replaceAll("[;=\\r\\n]", " ");
            fields = Collections.unmodifiableMap(new LinkedHashMap<>(fields)); // keeps the field order
        }

        /** PROPOSE content: type and price first, then the facts, then the description. */
        String toContent(String type) {
            Map<String, String> content = new LinkedHashMap<>();
            content.put("type", type);
            content.put("price", price(priceEur));
            content.putAll(fields);
            content.put("desc", description);
            return MessageFields.write(content);
        }
    }

    /** Offers sent with PROPOSE and not yet accepted or rejected, by conversation-id. */
    private final Map<String, Offer> openOffers = new HashMap<>();

    /** DF service type the Planner searches for: "transport" or "accommodation". */
    protected abstract String serviceType();

    /** Loads the dataset, keeping only entries that match the (lower-case) filters; returns how many were kept. */
    protected abstract int loadData(Set<String> filters) throws Exception;

    /** The best offer for this request, or null when nothing matches. */
    protected abstract Offer findOffer(TripRequest request);

    /** Why findOffer returned null, sent as the REFUSE content. */
    protected abstract String noOfferReason(TripRequest request);

    @Override
    protected void setup() {
        Set<String> filters = filtersFromArguments();
        int loaded;
        try {
            loaded = loadData(filters);
        } catch (Exception e) {
            System.err.println("[" + getLocalName() + "] could not load data: " + e.getMessage());
            doDelete();
            return;
        }
        if (loaded == 0) {
            System.err.println("[" + getLocalName() + "] warning: no data matches the filters " + filters);
        }

        DFAgentDescription dfd = new DFAgentDescription();
        dfd.setName(getAID());
        ServiceDescription sd = new ServiceDescription();
        sd.setType(serviceType());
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
                switch (msg.getPerformative()) {
                    case ACLMessage.CFP -> answerCfp(msg);
                    case ACLMessage.ACCEPT_PROPOSAL -> confirm(msg);
                    case ACLMessage.REJECT_PROPOSAL -> openOffers.remove(msg.getConversationId());
                    default -> { }
                }
            }
        });
        System.out.println("[" + getLocalName() + "] ready: " + serviceType() + ", " + loaded + " entries"
                + (filters.isEmpty() ? "" : " for " + filters));
    }

    @Override
    protected void takeDown() {
        try {
            DFService.deregister(this);
        } catch (FIPAException e) {
            // not registered, or the platform is shutting down
        }
    }

    private void answerCfp(ACLMessage cfp) {
        ACLMessage reply = cfp.createReply();
        TripRequest request;
        try {
            request = TripRequestCsv.fromMessageContent(cfp.getContent());
        } catch (IllegalArgumentException e) {
            reply.setPerformative(ACLMessage.REFUSE);
            reply.setContent("cannot read the request: " + e.getMessage());
            send(reply);
            return;
        }

        Offer offer = findOffer(request);
        if (offer == null) {
            reply.setPerformative(ACLMessage.REFUSE);
            reply.setContent(noOfferReason(request));
            System.out.println("[" + getLocalName() + "] REFUSE " + request.requestId() + ": " + reply.getContent());
        } else {
            openOffers.put(cfp.getConversationId(), offer);
            reply.setPerformative(ACLMessage.PROPOSE);
            reply.setContent(offer.toContent(serviceType()));
            System.out.println("[" + getLocalName() + "] PROPOSE " + request.requestId() + ": "
                    + price(offer.priceEur()) + " EUR " + offer.description());
        }
        send(reply);
    }

    private void confirm(ACLMessage accept) {
        ACLMessage reply = accept.createReply();
        Offer offer = openOffers.remove(accept.getConversationId());
        if (offer == null) {
            reply.setPerformative(ACLMessage.FAILURE);
            reply.setContent("no open offer for request " + accept.getConversationId());
        } else {
            reply.setPerformative(ACLMessage.INFORM);
            reply.setContent("Booking confirmed: " + offer.description());
        }
        send(reply);
    }

    private Set<String> filtersFromArguments() {
        Object[] args = getArguments(); // [0] is the config, then the values from config.properties
        Set<String> filters = new TreeSet<>();
        if (args != null) {
            for (int i = 1; i < args.length; i++) {
                String filter = args[i].toString().trim().toLowerCase(Locale.ROOT);
                if (!filter.isEmpty()) {
                    filters.add(filter);
                }
            }
        }
        return filters;
    }

    /** Money with exactly two decimals and a dot, e.g. 72.84. */
    protected static String price(double eur) {
        return MessageFields.money(eur);
    }

    /** Request limits without trailing zeros, e.g. 120 or 243.87. */
    protected static String num(double value) {
        return MessageFields.number(value);
    }
}
