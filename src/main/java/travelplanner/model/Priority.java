package travelplanner.model;

import java.util.Arrays;
import java.util.Locale;

/**
 * What matters most to the traveller. The Recommendation agent turns it into weights
 * for price, travel time and comfort when it ranks the plans.
 *
 * BALANCED weighs all three equally; it is also the default when a request does not say,
 * e.g. the sample requests, whose CSV has no priority column.
 */
public enum Priority {
    LOW_COST, FAST, COMFORT, BALANCED;

    /** Case-insensitive parse with a readable error message. */
    public static Priority parse(String text) {
        try {
            return valueOf(text.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(
                    "priority must be one of " + Arrays.toString(values()) + ", got '" + text + "'");
        }
    }
}
