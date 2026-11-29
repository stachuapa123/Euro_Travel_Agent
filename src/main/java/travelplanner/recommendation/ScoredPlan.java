package travelplanner.recommendation;

import travelplanner.model.MessageFields;

import java.util.Locale;

/** A plan with its three partial scores (0-1) and the weighted total. */
public record ScoredPlan(Plan plan, double priceScore, double timeScore, double comfortScore, double total) {

    /** Two-line summary for the ranking, e.g. "1. score 0.62  (price 0.51, time 0.47, comfort 0.88)  ...". */
    public String describe(int rank) {
        return String.format(Locale.ROOT,"%d. score %.2f  (price %.2f, time %.2f, comfort %.2f)  total %s EUR",
                rank, total, priceScore, timeScore, comfortScore, MessageFields.money(plan.totalPrice()))
                + "\n   outbound " + plan.outbound().agent() + " " + MessageFields.money(plan.outbound().price()) + " EUR"
                + ", return " + plan.ret().agent() + " " + MessageFields.money(plan.ret().price()) + " EUR"
                + ", stay " + plan.stay().agent() + " " + MessageFields.money(plan.stay().price()) + " EUR";
    }
}
