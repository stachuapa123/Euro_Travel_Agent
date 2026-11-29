package travelplanner.recommendation;

import java.util.ArrayList;
import java.util.List;

/** One candidate round trip: outbound leg, return leg and stay. */
public record Plan(LegOffer outbound, LegOffer ret, StayOffer stay) {

    public double totalPrice() {
        return outbound.price() + ret.price() + stay.price();
    }

    public int travelMinutes() {
        return outbound.durationMin() + ret.durationMin();
    }

    /** Every combination of one outbound, one return and one stay offer. */
    public static List<Plan> allCombinations(List<LegOffer> outbound, List<LegOffer> ret, List<StayOffer> stays) {
        List<Plan> plans = new ArrayList<>();
        for (LegOffer out : outbound) {
            for (LegOffer back : ret) {
                for (StayOffer stay : stays) {
                    plans.add(new Plan(out, back, stay));
                }
            }
        }
        return plans;
    }
}
