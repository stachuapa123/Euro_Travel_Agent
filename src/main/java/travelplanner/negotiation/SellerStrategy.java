package travelplanner.negotiation;

/**
 * PLACEHOLDER seller strategy used by ProviderAgent, so the buyer has someone to negotiate with.
 * Seller-side negotiation belongs to member 3 (Stage 1: Boulware, linear and Conceder sellers);
 * this version is linear only and can be replaced by giving Concession another beta.
 *
 * - Reservation value: the seller's hidden minimum price, never sent.
 * - Concession: linear, from the asking price (round 0, the PROPOSE answering the CFP)
 *   down to the minimum at round T = 6.
 * - Answer to the buyer's offer in round t:
 *     accept   if the offer is at least the seller's next price s(t+1);
 *     counter  with s(t+1) otherwise (sent as REJECT_PROPOSAL with the new price);
 *     withdraw after its round limit if the offer is still below the minimum.
 */
public final class SellerStrategy {

    /** Round limit T of the seller. */
    public static final int DEADLINE_ROUNDS = 6;

    private final double minimumPrice;
    private final Concession concession;

    public SellerStrategy(double askingPrice, double minimumPrice) {
        this.minimumPrice = Math.min(minimumPrice, askingPrice);
        this.concession = new Concession(askingPrice, this.minimumPrice, DEADLINE_ROUNDS,
                ConcessionStrategy.LINEAR.beta());
    }

    /** The seller's price in round t, rounded up to whole cents so it never goes below the minimum. */
    public double priceAt(int round) {
        return Math.ceil(concession.offerAt(round) * 100 - 1e-6) / 100;
    }

    /** The answer to the buyer's offer made in the given round. */
    public Move respond(double buyerOffer, int round) {
        if (round >= DEADLINE_ROUNDS) {
            return buyerOffer >= minimumPrice - 1e-9 ? Move.accept(buyerOffer) : Move.withdraw();
        }
        double next = priceAt(round + 1);
        if (buyerOffer >= next - 1e-9) {
            return Move.accept(buyerOffer);
        }
        return Move.counter(next);
    }
}
