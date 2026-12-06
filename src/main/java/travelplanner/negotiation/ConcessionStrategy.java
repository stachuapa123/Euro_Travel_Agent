package travelplanner.negotiation;

import travelplanner.model.Priority;

/**
 * The three concession strategies, as the beta of the concession formula
 * (see Concession). With p(t) = p0 + (pr - p0) * (t/T)^beta:
 *
 *   BOULWARE  beta > 1  concedes very little at first and a lot near the deadline
 *   LINEAR    beta = 1  concedes at a constant rate
 *   CONCEDER  beta < 1  makes large concessions early
 */
public enum ConcessionStrategy {
    BOULWARE(3.0),
    LINEAR(1.0),
    CONCEDER(1.0 / 3);

    private final double beta;

    ConcessionStrategy(double beta) {
        this.beta = beta;
    }

    public double beta() {
        return beta;
    }

    /**
     * The buyer's strategy for the traveller's priority, following when each one is useful:
     * - LOW_COST: Boulware, because it keeps more of the surplus (a lower price), at the risk of
     *   reaching the deadline.
     * - FAST and COMFORT: Conceder, because getting this particular plan matters more than the price
     *   ("reaching agreement is highly important").
     * - BALANCED: linear, in between.
     */
    public static ConcessionStrategy forPriority(Priority priority) {
        return switch (priority) {
            case LOW_COST -> BOULWARE;
            case FAST, COMFORT -> CONCEDER;
            case BALANCED -> LINEAR;
        };
    }
}
