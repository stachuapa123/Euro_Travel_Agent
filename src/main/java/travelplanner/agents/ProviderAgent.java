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
import travelplanner.negotiation.Move;
import travelplanner.negotiation.NegotiationProtocol;
import travelplanner.negotiation.SellerStrategy;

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
 *   price negotiation (protocol travel-negotiation, see NegotiationProtocol):
 *     Planner --PROPOSE(price, round)--> provider --ACCEPT_PROPOSAL / REJECT_PROPOSAL(counter) / REFUSE--> Planner
 *   Planner --ACCEPT_PROPOSAL(price)--> provider --INFORM("Booking confirmed: description")--> Planner
 *                                         --FAILURE(reason)--> Planner  when no offer is open or the price was not agreed
 *   Planner --CANCEL--> provider --INFORM--> Planner (booking undone, the offer stays open)
 *   Planner --REJECT_PROPOSAL--> provider (the open offer is dropped, no reply)
 *
 * Every CFP gets exactly one reply, because the Planner counts the answers it is still waiting for.
 *
 * PROPOSE content is key=value pairs (see MessageFields): always type (transport/accommodation),
 * price (total EUR) and desc (one-line text, last), plus the facts the subclass adds, e.g.
 *   type=transport;price=72.84;offerId=T0402;mode=TRAIN;...;durationMin=168;transfers=0;comfort=4.4;desc=...
 *
 * Seller-side negotiation here is a PLACEHOLDER (linear SellerStrategy) so the Planner's buyer side can
 * be run end to end; the seller strategies (Boulware, linear, Conceder) belong to member 3.
 *
 * Arguments (from config): optional filters after the config, e.g. operator names or accommodation
 * types; no filters means the whole dataset.
 */
public abstract class ProviderAgent extends Agent {

    /**
     * What a provider offers for one request: total (asking) price, the hidden minimum it would accept
     * in a negotiation (its reservation value, never sent), one-line description and
     * the facts to compare by.
     */
    protected record Offer(double priceEur, double minPriceEur, String description, Map<String, String> fields) {
        protected Offer {
            minPriceEur = Math.min(minPriceEur, priceEur);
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

    /** An offer sent with PROPOSE: its negotiation state and whether it is booked. */
    private static final class OpenOffer {
        final Offer offer;
        final SellerStrategy strategy;
        Double agreedPrice;   // set when the seller accepted the buyer's price
        boolean booked;

        OpenOffer(Offer offer) {
            this.offer = offer;
            this.strategy = new SellerStrategy(offer.priceEur(), offer.minPriceEur());
        }
    }

    /** Offers sent with PROPOSE and not yet rejected, by conversation-id. */
    private final Map<String, OpenOffer> openOffers = new HashMap<>();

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
                try {
                    switch (msg.getPerformative()) {
                        case ACLMessage.CFP -> answerCfp(msg);
                        case ACLMessage.PROPOSE -> negotiate(msg);
                        case ACLMessage.ACCEPT_PROPOSAL -> confirm(msg);
                        case ACLMessage.CANCEL -> cancel(msg);
                        case ACLMessage.REJECT_PROPOSAL -> openOffers.remove(msg.getConversationId());
                        default -> { }
                    }
                } catch (IllegalArgumentException e) {
                    // an unreadable price: answer instead of letting the exception stop the agent
                    ACLMessage reply = msg.createReply();
                    reply.setPerformative(ACLMessage.NOT_UNDERSTOOD);
                    reply.setContent(e.getMessage());
                    send(reply);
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
            openOffers.put(cfp.getConversationId(), new OpenOffer(offer));
            reply.setPerformative(ACLMessage.PROPOSE);
            reply.setContent(offer.toContent(serviceType()));
            System.out.println("[" + getLocalName() + "] PROPOSE " + request.requestId() + ": "
                    + price(offer.priceEur()) + " EUR " + offer.description());
        }
        send(reply);
    }

    /**
     * One round of the bilateral negotiation (alternating offers): the buyer
     * proposes a price and the seller accepts, rejects with a counter-offer or withdraws.
     */
    private void negotiate(ACLMessage propose) {
        ACLMessage reply = propose.createReply(); // keeps the conversation-id and the protocol
        OpenOffer open = openOffers.get(propose.getConversationId());
        if (open == null) {
            reply.setPerformative(ACLMessage.REFUSE);
            reply.setContent("no open offer for " + propose.getConversationId());
            send(reply);
            return;
        }
        double offered = NegotiationProtocol.priceOf(propose.getContent());
        int round = NegotiationProtocol.roundOf(propose.getContent());
        Move move = open.strategy.respond(offered, round);
        String id = propose.getConversationId();
        switch (move.kind()) {
            case ACCEPT -> {
                open.agreedPrice = move.price();
                reply.setPerformative(ACLMessage.ACCEPT_PROPOSAL);
                reply.setContent(NegotiationProtocol.price(move.price()));
                System.out.println("[" + getLocalName() + "] " + id + " round " + round + ": accepts "
                        + price(move.price()) + " EUR (asked " + price(open.offer.priceEur()) + ")");
            }
            case COUNTER -> {
                reply.setPerformative(ACLMessage.REJECT_PROPOSAL);
                reply.setContent(NegotiationProtocol.offer(move.price(), round));
                System.out.println("[" + getLocalName() + "] " + id + " round " + round + ": rejects "
                        + price(offered) + " EUR, counter " + price(move.price()) + " EUR");
            }
            case WITHDRAW -> {
                // the reason does not reveal the minimum price (reservation values stay private)
                reply.setPerformative(ACLMessage.REFUSE);
                reply.setContent("round limit reached, " + price(offered) + " EUR is too low");
                System.out.println("[" + getLocalName() + "] " + id + " round " + round + ": withdraws");
            }
        }
        send(reply);
    }

    /**
     * The Contract Net award: ACCEPT_PROPOSAL books the offer at the agreed price
     * (or at the asking price when there was no negotiation), answered with INFORM or FAILURE.
     */
    private void confirm(ACLMessage accept) {
        ACLMessage reply = accept.createReply();
        OpenOffer open = openOffers.get(accept.getConversationId());
        if (open == null) {
            reply.setPerformative(ACLMessage.FAILURE);
            reply.setContent("no open offer for request " + accept.getConversationId());
            send(reply);
            return;
        }
        double agreed = open.agreedPrice != null ? open.agreedPrice : open.offer.priceEur();
        String content = accept.getContent();
        double price = content == null || content.isBlank() ? agreed : NegotiationProtocol.priceOf(content);
        if (price < agreed - 0.005) {
            reply.setPerformative(ACLMessage.FAILURE);
            reply.setContent(price(price) + " EUR was not agreed");
        } else {
            open.booked = true;
            reply.setPerformative(ACLMessage.INFORM);
            reply.setContent("Booking confirmed: " + open.offer.description() + " for " + price(price) + " EUR");
        }
        send(reply);
    }

    /** Rollback (Cancel meta-protocol): undo the booking, answer INFORM or FAILURE. */
    private void cancel(ACLMessage cancel) {
        ACLMessage reply = cancel.createReply();
        OpenOffer open = openOffers.get(cancel.getConversationId());
        if (open != null && open.booked) {
            open.booked = false;
            reply.setPerformative(ACLMessage.INFORM);
            reply.setContent("Booking cancelled");
            System.out.println("[" + getLocalName() + "] " + cancel.getConversationId() + ": booking cancelled");
        } else {
            reply.setPerformative(ACLMessage.FAILURE);
            reply.setContent("nothing booked for " + cancel.getConversationId());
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
