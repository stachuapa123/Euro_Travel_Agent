package travelplanner.model;

/**
 * The three parts of a round trip. The Planner asks for offers for each part separately and
 * commits to a plan only when every part has one.
 *
 * key is used in messages: the conversation-id of a part is request_id + "/" + key (e.g. R0001/out),
 * and the Recommender's answer names the chosen provider per key (e.g. out=transport1;ret=...).
 */
public enum TripPart {
    OUTBOUND("out", "outbound"),
    RETURN("ret", "return"),
    STAY("stay", "stay");

    private final String key;
    private final String label;

    TripPart(String key, String label) {
        this.key = key;
        this.label = label;
    }

    public String key() {
        return key;
    }

    public String label() {
        return label;
    }

    public static TripPart fromKey(String key) {
        for (TripPart part : values()) {
            if (part.key.equals(key)) {
                return part;
            }
        }
        throw new IllegalArgumentException("unknown trip part '" + key + "'");
    }
}
