package travelplanner.negotiation;

import travelplanner.model.MessageFields;
import travelplanner.model.TripPart;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * One plan of the Recommender's ranking, as sent in its INFORM, e.g.
 *
 *   rank=1;out=transport1;ret=transport2;stay=hotel1;score=0.66
 *
 * The Planner negotiates the plans in this order: if a plan fails, the next one is the fallback
 * (Stage 1: "if any part fails, it releases the others and tries the next plan";
 * the disagreement outcome d of one plan is falling back to the next).
 */
public record RankedPlan(int rank, Map<TripPart, String> agents, double score) {

    public RankedPlan {
        agents = new EnumMap<>(agents);
    }

    /** The provider chosen for a part. */
    public String agent(TripPart part) {
        return agents.get(part);
    }

    public String toLine() {
        Map<String, String> f = new LinkedHashMap<>();
        f.put("rank", Integer.toString(rank));
        for (TripPart part : TripPart.values()) {
            f.put(part.key(), agents.get(part));
        }
        f.put("score", String.format(Locale.ROOT, "%.2f", score));
        return MessageFields.write(f);
    }

    public static RankedPlan parse(String line) {
        Map<String, String> f = MessageFields.read(line);
        Map<TripPart, String> agents = new EnumMap<>(TripPart.class);
        for (TripPart part : TripPart.values()) {
            agents.put(part, MessageFields.get(f, part.key()));
        }
        return new RankedPlan((int) MessageFields.number(f, "rank"), agents, MessageFields.number(f, "score"));
    }

    /** True for a line of the Recommender's INFORM that describes a ranked plan. */
    public static boolean isPlanLine(String line) {
        return line.startsWith("rank=");
    }
}
