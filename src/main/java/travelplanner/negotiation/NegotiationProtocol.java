package travelplanner.negotiation;

import travelplanner.model.MessageFields;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Names and content shared by the buyer (Planner) and the sellers (providers) for the price
 * negotiation that follows the Contract Net bids.
 *
 * Every negotiation, commit and cancel message carries protocol = PROTOCOL (the
 * "protocol" parameter names the interaction protocol of a conversation) and the conversation-id of
 * the trip part (e.g. R0001/out). That lets the Planner give each reply to the behaviour that runs
 * that negotiation.
 *
 * Bilateral negotiation (PROPOSE, REJECT-PROPOSAL, PROPOSE, ACCEPT-PROPOSAL):
 *   Planner --PROPOSE(price, round)--> seller             the buyer's offer
 *   seller --ACCEPT_PROPOSAL(price)--> Planner            deal at the buyer's price, repeated unchanged (not booked yet)
 *   seller --REJECT_PROPOSAL(price, round)--> Planner     rejected, with the seller's counter-offer
 *   seller --REFUSE(reason)--> Planner                    the seller withdraws
 * Commit and rollback (Contract Net award; Cancel meta-protocol):
 *   Planner --ACCEPT_PROPOSAL(price)--> seller --INFORM / FAILURE--> Planner
 *   Planner --CANCEL--> seller --INFORM--> Planner        booking undone, the deal stays open
 * Release, as before: Planner --REJECT_PROPOSAL--> seller (no reply).
 */
public final class NegotiationProtocol {

    public static final String PROTOCOL = "travel-negotiation";

    private NegotiationProtocol() {
    }

    /** "price=80.00;round=2". */
    public static String offer(double price, int round) {
        Map<String, String> f = new LinkedHashMap<>();
        f.put("price", MessageFields.money(price));
        f.put("round", Integer.toString(round));
        return MessageFields.write(f);
    }

    /** "price=80.00". */
    public static String price(double price) {
        return MessageFields.write(Map.of("price", MessageFields.money(price)));
    }

    public static double priceOf(String content) {
        return MessageFields.number(MessageFields.read(content), "price");
    }

    public static int roundOf(String content) {
        return (int) MessageFields.number(MessageFields.read(content), "round");
    }
}
