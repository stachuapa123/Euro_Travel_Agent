package travelplanner.negotiation;

/**
 * Time-dependent concession: the offer an agent makes in round t of a negotiation.
 *
 * The "bounded normalized model":
 *
 *   p(t) = p0 + (pr - p0) * (t / T)^beta
 *
 *   p0   initial offer
 *   pr   reservation value (the worst price the agent accepts)
 *   T    deadline, here counted in rounds
 *   t    current round
 *   beta concession pattern (see ConcessionStrategy)
 *
 * The same formula serves both sides: a buyer starts low and rises (p0 < pr), a seller starts
 * high and falls (p0 > pr). t is clamped to [0, T], so p(t) always lies between p0 and pr and
 * no offer goes beyond the reservation value.
 *
 * Plain Java with no JADE types, so it can be tested on its own.
 */
public record Concession(double initialOffer, double reservationValue, int deadline, double beta) {

    public Concession {
        if (deadline < 1) {
            throw new IllegalArgumentException("deadline must be at least 1 round, got " + deadline);
        }
        if (beta <= 0) {
            throw new IllegalArgumentException("beta must be positive, got " + beta);
        }
    }

    /** p(t): the offer for round t (0 = opening offer, deadline = reservation value). */
    public double offerAt(int round) {
        double t = Math.max(0, Math.min(round, deadline));
        return initialOffer + (reservationValue - initialOffer) * Math.pow(t / deadline, beta);
    }
}
