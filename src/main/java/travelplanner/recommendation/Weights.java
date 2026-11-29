package travelplanner.recommendation;

import travelplanner.model.Priority;

/**
 * How much price, travel time and comfort count in a plan's score. The three weights add up to 1.
 *
 * The user's priority decides them: the chosen criterion gets 0.6 and the other two 0.2 each,
 * so they still break ties between plans that are equally good on the main one.
 */
public record Weights(double price, double time, double comfort) {

    public static Weights forPriority(Priority priority) {
        return switch (priority) {
            case LOW_COST -> new Weights(0.6, 0.2, 0.2);
            case FAST -> new Weights(0.2, 0.6, 0.2);
            case COMFORT -> new Weights(0.2, 0.2, 0.6);
            case BALANCED -> new Weights(1.0 / 3, 1.0 / 3, 1.0 / 3);
        };
    }
}
