package travelplanner.recommendation;

import travelplanner.model.MessageFields;

import java.util.Map;

/** A transport offer for one leg of the trip, as the Recommender sees it. */
public record LegOffer(String agent, double price, int durationMin, int transfers, double comfort,
                       String description) {

    /** From the fields of a transport PROPOSE (see ProviderAgent) plus the agent name. */
    public static LegOffer fromFields(Map<String, String> f) {
        return new LegOffer(
                MessageFields.get(f, "agent"),
                MessageFields.number(f, "price"),
                (int) MessageFields.number(f, "durationMin"),
                (int) MessageFields.number(f, "transfers"),
                MessageFields.number(f, "comfort"),
                f.getOrDefault("desc", ""));
    }
}
