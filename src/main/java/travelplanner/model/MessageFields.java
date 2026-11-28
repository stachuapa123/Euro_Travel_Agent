package travelplanner.model;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Reads and writes ACL message content as "key=value" pairs separated by ';', e.g.
 *
 *   type=transport;price=72.84;durationMin=168;transfers=0;comfort=3.8;desc=TRAIN DanubeExpress ...
 *
 * Unlike fixed columns, fields can be read by name, so a receiver only uses the fields it needs
 * and new fields can be added without breaking it. Values never contain ';', '=' or line breaks:
 * write() replaces them with spaces. Keys keep their insertion order.
 */
public final class MessageFields {

    private MessageFields() {
    }

    /** "k1=v1;k2=v2;..." from the given fields, in their order. */
    public static String write(Map<String, String> fields) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : fields.entrySet()) {
            if (sb.length() > 0) {
                sb.append(';');
            }
            sb.append(e.getKey()).append('=').append(clean(e.getValue()));
        }
        return sb.toString();
    }

    /** The fields of "k1=v1;k2=v2;...", in their order. */
    public static Map<String, String> read(String content) {
        if (content == null || content.isBlank()) {
            throw new IllegalArgumentException("empty message content");
        }
        Map<String, String> fields = new LinkedHashMap<>();
        for (String part : content.trim().split(";")) {
            int eq = part.indexOf('=');
            if (eq <= 0) {
                throw new IllegalArgumentException("expected key=value, got '" + part + "'");
            }
            fields.put(part.substring(0, eq).trim(), part.substring(eq + 1).trim());
        }
        return fields;
    }

    /** The value of a field that must be present. */
    public static String get(Map<String, String> fields, String key) {
        String value = fields.get(key);
        if (value == null) {
            throw new IllegalArgumentException("missing field '" + key + "'");
        }
        return value;
    }

    /** The value of a numeric field that must be present. */
    public static double number(Map<String, String> fields, String key) {
        return TripRequestCsv.parseDouble(key, get(fields, key));
    }

    /** Money with exactly two decimals and a dot, e.g. 72.84. */
    public static String money(double eur) {
        return BigDecimal.valueOf(eur).setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    /** A number without trailing zeros and with a dot, e.g. 120 or 4.8. */
    public static String number(double value) {
        return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
    }

    public static String yesNo(boolean value) {
        return value ? "yes" : "no";
    }

    private static String clean(String value) {
        return value == null ? "" : value.replaceAll("[;=\\r\\n]", " ").trim();
    }
}
