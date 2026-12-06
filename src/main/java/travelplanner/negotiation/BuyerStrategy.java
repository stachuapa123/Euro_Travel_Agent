package travelplanner.negotiation;

import travelplanner.model.Priority;

/**
 * The Planner's (buyer's) strategy for the price of one part of a plan: the outbound trip, the
 * return trip or the stay. It is negotiated with one seller in alternating offers (bilateral
 * negotiation).
 *
 * - Reservation value: the most the buyer pays for this part,
 *     pr = min(asking price, part budget x (1 + 15%))
 *   The buyer never pays more than the seller first asked. The part budget is the user's limit
 *   (max_transport_eur for a trip, nights x max_hotel_per_night_eur for the stay), plus the 15% leeway
 *   for a good offer from our Stage 1 design. The value is private: it is never put in a message,
 *   because "revealing a limit" lets the other side take the whole surplus.
 * - Opening offer p0 = 80% of the asking price, like the spec's "Buyer: 80" example.
 * - Concession: offer(t) = p0 + (pr - p0) * (t/T)^beta, with the deadline T = 5 rounds
 *   and beta from the traveller's priority (ConcessionStrategy.forPriority).
 *
 * Plain Java with no JADE types; the Planner's PartNegotiationBehaviour sends the offers as ACL messages.
 */
public final class BuyerStrategy {

    /** Opening offer as a share of the asking price. */
    public static final double OPENING_SHARE = 0.80;
    /** How far over the user's limit for a part the buyer may go (Stage 1: "15% leeway if the offer is good"). */
    public static final double BUDGET_LEEWAY = 0.15;
    /** Deadline T: the last round in which the buyer makes an offer (rounds 0..T). */
    public static final int DEADLINE_ROUNDS = 5;

    private final double askingPrice;
    private final ConcessionStrategy strategy;
    private final Concession concession;

    public BuyerStrategy(double askingPrice, double partBudget, Priority priority) {
        this.askingPrice = askingPrice;
        this.strategy = ConcessionStrategy.forPriority(priority);
        double reservation = Math.min(askingPrice, partBudget * (1 + BUDGET_LEEWAY));
        double opening = Math.min(askingPrice * OPENING_SHARE, reservation);
        this.concession = new Concession(opening, reservation, DEADLINE_ROUNDS, strategy.beta());
    }

    public ConcessionStrategy strategy() {
        return strategy;
    }

    public double askingPrice() {
        return askingPrice;
    }

    /** The private reservation value pr; for logs on the buyer's own side only, never sent. */
    public double reservationValue() {
        return concession.reservationValue();
    }

    /** The buyer's offer in round t, rounded down to whole cents so it never exceeds pr. */
    public double offerAt(int round) {
        return Math.floor(concession.offerAt(round) * 100 + 1e-6) / 100;
    }

    /**
     * Evaluates the seller's counter-offer after the buyer's offer of the given round
     * (accept when the proposal is good enough, counteroffer while agreement still seems
     * possible, withdraw when it is not):
     * - accept the counter if it is no higher than what the buyer would offer next anyway;
     * - after the deadline, accept it only if it is within the reservation value, otherwise withdraw;
     * - otherwise counter with the next offer on the concession curve.
     */
    public Move decide(double counter, int round) {
        int next = round + 1;
        if (next > DEADLINE_ROUNDS) {
            return counter <= reservationValue() + 1e-9 ? Move.accept(counter) : Move.withdraw();
        }
        double myNext = offerAt(next);
        if (counter <= myNext + 1e-9) {
            return Move.accept(counter);
        }
        return Move.counter(myNext);
    }
}
