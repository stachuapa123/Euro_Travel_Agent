package travelplanner.agents;

import travelplanner.model.ProviderCsv;
import travelplanner.model.TransportMode;
import travelplanner.model.TransportOption;
import travelplanner.model.TripRequest;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Transport provider. Offers the cheapest connection of its operators for the leg named in the CFP
 * (request origin -> destination) that fits the preferred mode, the time limit and the transport budget.
 *
 * Arguments (from config): operator names from the provider column of the transport data, e.g.
 *   transport1:travelplanner.agents.TransportAgent(AlpineRail,CentralExpress)
 * No operators means all connections in the data.
 */
public class TransportAgent extends ProviderAgent {

    /**
     * Placeholder hidden minimum for negotiation (the seller's reservation value):
     * the transport data has no discount column, so every connection may drop up to 10% below its price.
     */
    private static final double MAX_DISCOUNT = 0.10;

    private List<TransportOption> options = List.of();

    @Override
    protected String serviceType() {
        return "transport";
    }

    @Override
    protected int loadData(Set<String> operators) throws Exception {
        options = ProviderCsv.load(ProviderCsv.TRANSPORT_RESOURCE, TransportOption.HEADER, TransportOption::fromCsvRow)
                .stream()
                .filter(o -> operators.isEmpty() || operators.contains(o.provider().toLowerCase(Locale.ROOT)))
                .toList();
        return options.size();
    }

    @Override
    protected Offer findOffer(TripRequest request) {
        return options.stream()
                .filter(o -> matches(o, request))
                .min(Comparator.comparingDouble(TransportOption::priceEur))
                .map(o -> new Offer(o.priceEur(), o.priceEur() * (1 - MAX_DISCOUNT), o.describe(), o.offerFields()))
                .orElse(null);
    }

    @Override
    protected String noOfferReason(TripRequest request) {
        String mode = request.preferredMode() == TransportMode.ANY ? "" : request.preferredMode() + " ";
        return "no " + mode + "connection " + request.origin() + "-" + request.destination()
                + " within " + num(request.maxTransportEur()) + " EUR and " + request.maxTransportDurationMin() + " min";
    }

    private static boolean matches(TransportOption o, TripRequest r) {
        return o.originCity().equalsIgnoreCase(r.origin())
                && o.destinationCity().equalsIgnoreCase(r.destination())
                && (r.preferredMode() == TransportMode.ANY || o.mode() == r.preferredMode())
                && o.durationMin() <= r.maxTransportDurationMin()
                && o.priceEur() <= r.maxTransportEur();
    }
}
