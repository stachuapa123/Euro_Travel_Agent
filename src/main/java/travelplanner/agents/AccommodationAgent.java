package travelplanner.agents;

import travelplanner.model.AccommodationOffer;
import travelplanner.model.ProviderCsv;
import travelplanner.model.TripRequest;

import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * Accommodation provider. Offers the cheapest of its properties in the destination city that meets the
 * minimum rating, the maximum distance from the centre and the nightly budget. The proposed price is the
 * total for all nights.
 *
 * Arguments (from config): property types from the type column of the accommodation data, e.g.
 *   hotel2:travelplanner.agents.AccommodationAgent(hostel,guesthouse)
 * No types means all properties in the data.
 */
public class AccommodationAgent extends ProviderAgent {

    private List<AccommodationOffer> properties = List.of();

    @Override
    protected String serviceType() {
        return "accommodation";
    }

    @Override
    protected int loadData(Set<String> types) throws Exception {
        properties = ProviderCsv.load(ProviderCsv.ACCOMMODATION_RESOURCE, AccommodationOffer.HEADER,
                        AccommodationOffer::fromCsvRow)
            .stream()
            .filter(p -> types.isEmpty() || types.contains(p.type()))
            .toList();
        return properties.size();
    }

    @Override
    protected Offer findOffer(TripRequest request) {
        return properties.stream()
            .filter(p -> matches(p, request))
            .min(Comparator.comparingDouble(AccommodationOffer::nightlyPriceEur))
            .map(p -> new Offer(p.nightlyPriceEur() * request.nights(), minimumPrice(p, request.nights()),
                    p.describe() + ", " + request.nights() + " night(s) x " + price(p.nightlyPriceEur()) + " EUR",
                    p.offerFields(request.nights())))
            .orElse(null);
    }

    /**
     * Hidden minimum for negotiation (the seller's reservation value), from the data:
     * the total price less max_discount_percent when negotiation_enabled is yes, otherwise the full price.
     */
    private static double minimumPrice(AccommodationOffer p, int nights) {
        double discount = p.negotiationEnabled() ? p.maxDiscountPercent() / 100.0 : 0;
        return p.nightlyPriceEur() * nights * (1 - discount);
    }

    @Override
    protected String noOfferReason(TripRequest request) {
        return "no stay in " + request.destination() + " within " + num(request.maxHotelPerNightEur())
            + " EUR/night, rating >= " + num(request.minHotelRating())
            + ", <= " + num(request.maxCenterDistanceKm()) + " km from centre";
    }

    private static boolean matches(AccommodationOffer p, TripRequest r) {
        return p.city().equalsIgnoreCase(r.destination())
            && p.rating() >= r.minHotelRating()
            && p.distanceCenterKm() <= r.maxCenterDistanceKm()
            && p.nightlyPriceEur() <= r.maxHotelPerNightEur();
    }
}
