package travelplanner.recommendation;

import travelplanner.model.TripRequest;

import java.util.Comparator;
import java.util.List;

/**
 * Scores round-trip plans for one trip request:
 *
 *   Score(plan) = w_price * PriceScore + w_time * TimeScore + w_comfort * ComfortScore
 *
 * with the weights taken from the user's priority (see Weights). Every partial score is between
 * 0 and 1 (higher is better) and is measured against the user's own limits or fixed scales,
 * not against the other plans, so a small price difference stays a small score difference:
 *
 *   PriceScore   = 1 - total price / budget,
 *                  budget = 2 x max_transport_eur + nights x max_hotel_per_night_eur
 *   TimeScore    = 1 - (outbound + return minutes) / (2 x max_transport_duration_min)
 *   ComfortScore = 0.6 x stay comfort + 0.4 x average leg comfort
 *     stay comfort = 0.5 x rating/10 + 0.25 x stars/5
 *                    + 0.15 x (1 - distance / max_center_distance_km) + 0.10 x breakfast
 *     leg comfort  = 0.7 x comfort/5 + 0.3 x (1 - changes/2), two or more changes count as 2
 *
 * Plain Java with no JADE types, so it can be tested on its own.
 */
public final class PlanScorer {

    private static final double MAX_TRANSPORT_COMFORT = 5.0;
    private static final double MAX_RATING = 10.0;
    private static final double MAX_STARS = 5.0;
    private static final int MAX_COUNTED_CHANGES = 2;

    private final TripRequest trip;
    private final Weights weights;

    public PlanScorer(TripRequest trip) {
        this.trip = trip;
        this.weights = Weights.forPriority(trip.priority());
    }

    public Weights weights() {
        return weights;
    }

    /** The user's total budget for the round trip, derived from the per-part limits. */
    public double budget() {
        return 2 * trip.maxTransportEur() + trip.nights() * trip.maxHotelPerNightEur();
    }

    public ScoredPlan score(Plan plan) {
        double price = clamp(1 - plan.totalPrice() / budget());
        double time = clamp(1 - plan.travelMinutes() / (2.0 * trip.maxTransportDurationMin()));
        double comfort = 0.6 * stayComfort(plan.stay())
                + 0.4 * (legComfort(plan.outbound()) + legComfort(plan.ret())) / 2;
        double total = weights.price() * price + weights.time() * time + weights.comfort() * comfort;
        return new ScoredPlan(plan, price, time, comfort, total);
    }

    /** All plans scored, best first; equal scores are ordered by the lower total price. */
    public List<ScoredPlan> rank(List<Plan> plans) {
        return plans.stream()
                .map(this::score)
                .sorted(Comparator.comparingDouble(ScoredPlan::total).reversed()
                        .thenComparingDouble(s -> s.plan().totalPrice()))
                .toList();
    }

    private double stayComfort(StayOffer s) {
        return 0.5 * clamp(s.rating() / MAX_RATING)
                + 0.25 * clamp(s.stars() / MAX_STARS)
                + 0.15 * clamp(1 - s.distanceKm() / trip.maxCenterDistanceKm())
                + 0.10 * (s.breakfast() ? 1 : 0);
    }

    private static double legComfort(LegOffer leg) {
        double changes = Math.min(leg.transfers(), MAX_COUNTED_CHANGES);
        return 0.7 * clamp(leg.comfort() / MAX_TRANSPORT_COMFORT)
                + 0.3 * (1 - changes / MAX_COUNTED_CHANGES);
    }

    private static double clamp(double v) {
        return Math.max(0, Math.min(1, v));
    }
}
