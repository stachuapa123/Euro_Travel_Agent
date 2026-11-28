package travelplanner.model;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Reads the provider datasets bundled under src/main/resources/data:
 * one header line, then one record per line.
 */
public final class ProviderCsv {

    public static final String TRANSPORT_RESOURCE = "/data/europe_travel_transport.csv";
    public static final String ACCOMMODATION_RESOURCE = "/data/europe_travel_accommodation.csv";

    private ProviderCsv() {
    }

    /** Loads a classpath CSV, checks its header and parses every data line with rowParser. */
    public static <T> List<T> load(String resource, String expectedHeader, Function<String, T> rowParser)
            throws IOException {
        try (InputStream stream = ProviderCsv.class.getResourceAsStream(resource)) {
            if (stream == null) {
                throw new IOException(resource + " not found on the classpath");
            }
            BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
            String header = reader.readLine();
            if (header == null || !header.trim().equals(expectedHeader)) {
                throw new IOException(resource + ": unexpected CSV header: " + header);
            }
            List<T> records = new ArrayList<>();
            String line;
            int lineNo = 1;
            while ((line = reader.readLine()) != null) {
                lineNo++;
                line = line.trim();
                if (line.isEmpty()) {
                    continue;
                }
                try {
                    records.add(rowParser.apply(line));
                } catch (IllegalArgumentException e) {
                    throw new IOException(resource + " line " + lineNo + ": " + e.getMessage(), e);
                }
            }
            return records;
        }
    }

    /** Splits one data line and checks it has as many columns as the header. */
    static String[] split(String row, String header) {
        String[] fields = row.split(",", -1);
        int columns = header.split(",").length;
        if (fields.length != columns) {
            throw new IllegalArgumentException("expected " + columns + " columns, got " + fields.length + ": " + row);
        }
        for (int i = 0; i < fields.length; i++) {
            fields[i] = fields[i].trim();
        }
        return fields;
    }
}
