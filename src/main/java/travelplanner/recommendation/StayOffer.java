package travelplanner.recommendation;

import travelplanner.model.MessageFields;
import travelplanner.model.TripRequestCsv;

import java.util.Map;

/** An accommodation offer for the whole stay, as the Recommender sees it. */
public record StayOffer(String agent, double price, int stars, double rating, double distanceKm,
                        boolean breakfast, String description) {

    /** From the fields of an accommodation PROPOSE (see ProviderAgent) plus the agent name. */
    public static StayOffer fromFields(Map<String, String> f) {
        return new StayOffer(
                MessageFields.get(f, "agent"),
                MessageFields.number(f, "price"),
                (int) MessageFields.number(f, "stars"),
                MessageFields.number(f, "rating"),
                MessageFields.number(f, "distanceKm"),
                TripRequestCsv.parseYesNo("breakfast", MessageFields.get(f, "breakfast")),
                f.getOrDefault("desc", ""));
    }
}
