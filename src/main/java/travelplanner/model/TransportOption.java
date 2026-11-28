package travelplanner.model;

import static travelplanner.model.TripRequestCsv.parseDouble;
import static travelplanner.model.TripRequestCsv.parseInt;
import static travelplanner.model.TripRequestCsv.parseYesNo;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One connection from europe_travel_transport.csv. Field names match the CSV columns:
 *
 * option_id, mode, provider, origin_city, origin_country, destination_city, destination_country,
 * departure_time, arrival_time, duration_min, price_eur, transfers, comfort_score, refundable
 */
public record TransportOption(
        String optionId,
        TransportMode mode,
        String provider,
        String originCity,
        String originCountry,
        String destinationCity,
        String destinationCountry,
        String departureTime,
        String arrivalTime,
        int durationMin,
        double priceEur,
        int transfers,
        double comfortScore,
        boolean refundable) {

    public static final String HEADER = "option_id,mode,provider,origin_city,origin_country,destination_city,"
            + "destination_country,departure_time,arrival_time,duration_min,price_eur,transfers,comfort_score,"
            + "refundable";

    public static TransportOption fromCsvRow(String row) {
        String[] f = ProviderCsv.split(row, HEADER);
        return new TransportOption(
                f[0],
                TransportMode.parse(f[1]),
                f[2],
                f[3],
                f[4],
                f[5],
                f[6],
                f[7],
                f[8],
                parseInt("duration_min", f[9]),
                parseDouble("price_eur", f[10]),
                parseInt("transfers", f[11]),
                parseDouble("comfort_score", f[12]),
                parseYesNo("refundable", f[13]));
    }

    /** Fields sent in a PROPOSE for this connection, e.g. durationMin, transfers and comfort, not only the price. */
    public Map<String, String> offerFields() {
        Map<String, String> f = new LinkedHashMap<>();
        f.put("offerId", optionId);
        f.put("mode", mode.name());
        f.put("provider", provider);
        f.put("from", originCity);
        f.put("to", destinationCity);
        f.put("departure", departureTime);
        f.put("arrival", arrivalTime);
        f.put("durationMin", Integer.toString(durationMin));
        f.put("transfers", Integer.toString(transfers));
        f.put("comfort", MessageFields.number(comfortScore));
        f.put("refundable", MessageFields.yesNo(refundable));
        return f;
    }

    /** One-line summary, e.g. "TRAIN DanubeExpress Krakow-Warsaw 05:05-07:53 2h 48min 0 changes". */
    public String describe() {
        return mode + " " + provider + " " + originCity + "-" + destinationCity + " "
                + departureTime + "-" + arrivalTime + " " + (durationMin / 60) + "h " + (durationMin % 60) + "min "
                + transfers + (transfers == 1 ? " change" : " changes");
    }
}
