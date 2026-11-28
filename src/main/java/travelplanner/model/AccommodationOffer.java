package travelplanner.model;

import static travelplanner.model.TripRequestCsv.parseDouble;
import static travelplanner.model.TripRequestCsv.parseInt;
import static travelplanner.model.TripRequestCsv.parseYesNo;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * One property from europe_travel_accommodation.csv. Field names match the CSV columns:
 *
 * property_id, property_name, city, country, type, stars, rating, distance_center_km, nightly_price_eur,
 * breakfast_included, free_cancellation, wifi, capacity, negotiation_enabled, max_discount_percent
 */
public record AccommodationOffer(
        String propertyId,
        String propertyName,
        String city,
        String country,
        String type,
        int stars,
        double rating,
        double distanceCenterKm,
        double nightlyPriceEur,
        boolean breakfastIncluded,
        boolean freeCancellation,
        boolean wifi,
        int capacity,
        boolean negotiationEnabled,
        int maxDiscountPercent) {

    public static final String HEADER = "property_id,property_name,city,country,type,stars,rating,"
            + "distance_center_km,nightly_price_eur,breakfast_included,free_cancellation,wifi,capacity,"
            + "negotiation_enabled,max_discount_percent";

    public static AccommodationOffer fromCsvRow(String row) {
        String[] f = ProviderCsv.split(row, HEADER);
        return new AccommodationOffer(
                f[0],
                f[1],
                f[2],
                f[3],
                f[4].toLowerCase(Locale.ROOT),
                parseInt("stars", f[5]),
                parseDouble("rating", f[6]),
                parseDouble("distance_center_km", f[7]),
                parseDouble("nightly_price_eur", f[8]),
                parseYesNo("breakfast_included", f[9]),
                parseYesNo("free_cancellation", f[10]),
                parseYesNo("wifi", f[11]),
                parseInt("capacity", f[12]),
                parseYesNo("negotiation_enabled", f[13]),
                parseInt("max_discount_percent", f[14]));
    }

    /** Fields sent in a PROPOSE for a stay of that many nights; max_discount_percent stays private. */
    public Map<String, String> offerFields(int nights) {
        Map<String, String> f = new LinkedHashMap<>();
        f.put("offerId", propertyId);
        f.put("name", propertyName);
        f.put("city", city);
        f.put("propertyType", type);
        f.put("stars", Integer.toString(stars));
        f.put("rating", num(rating));
        f.put("distanceKm", num(distanceCenterKm));
        f.put("breakfast", MessageFields.yesNo(breakfastIncluded));
        f.put("freeCancellation", MessageFields.yesNo(freeCancellation));
        f.put("nights", Integer.toString(nights));
        f.put("nightlyPrice", MessageFields.money(nightlyPriceEur));
        f.put("negotiable", MessageFields.yesNo(negotiationEnabled));
        return f;
    }

    /** One-line summary, e.g. "Guesthouse City Inn 001, Prague, 4*, rating 7.1, 2.8 km from centre". */
    public String describe() {
        return Character.toUpperCase(type.charAt(0)) + type.substring(1) + " " + propertyName + ", " + city
                + ", " + stars + "*, rating " + num(rating) + ", " + num(distanceCenterKm) + " km from centre"
                + (breakfastIncluded ? ", breakfast" : "");
    }

    private static String num(double v) {
        return BigDecimal.valueOf(v).stripTrailingZeros().toPlainString();
    }
}
