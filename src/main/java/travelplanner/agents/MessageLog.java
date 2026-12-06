package travelplanner.agents;

import jade.core.AID;
import jade.core.Agent;
import jade.lang.acl.ACLMessage;
import travelplanner.model.MessageFields;
import travelplanner.model.TripRequest;
import travelplanner.model.TripRequestCsv;
import travelplanner.negotiation.RankedPlan;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Properties;

/**
 * Message trace: every agent sends its ACL messages through send(agent, message), which prints one
 * line per message before sending it, so the console shows the whole conversation between agents:
 *
 *   >> R0001/out  planner -> transport1, transport2, transport3  CFP  trip Krakow -> Warsaw, 5 night(s), ...
 *   >> R0001/out  transport1 -> planner  PROPOSE  price 72.84 EUR, TRAIN DanubeExpress Krakow-Warsaw ...
 *
 * Columns: conversation-id, sender -> receiver(s), performative, a short summary of the content
 * (the main ACL message parameters). Agent.send() is final in JADE, so the trace
 * cannot be added by overriding it.
 *
 * Switched off with log.messages=false in config.properties.
 */
public final class MessageLog {

    private static final int MAX_SUMMARY = 110;

    private static volatile boolean enabled = true;

    private MessageLog() {
    }

    /** Reads log.messages from the config (default true). */
    public static void configure(Properties config) {
        enabled = !"false".equalsIgnoreCase(config.getProperty("log.messages", "true").trim());
        if (enabled) {
            System.out.println("Message trace on (log.messages=false switches it off). Each line:");
            System.out.println("  >> conversation-id  sender -> receiver(s)  PERFORMATIVE  content");
        }
    }

    /** Prints the message (when the trace is on), then sends it. */
    public static void send(Agent sender, ACLMessage msg) {
        if (enabled) {
            System.out.println(line(sender, msg));
        }
        sender.send(msg);
    }

    static String line(Agent sender, ACLMessage msg) {
        String id = msg.getConversationId() == null ? "-" : msg.getConversationId();
        String summary = summarize(msg.getContent());
        return String.format("  >> %-11s %s -> %s  %s%s", id, sender.getLocalName(), receivers(msg),
                ACLMessage.getPerformative(msg.getPerformative()), summary.isEmpty() ? "" : "  " + summary);
    }

    private static String receivers(ACLMessage msg) {
        List<String> names = new ArrayList<>();
        for (Iterator<?> it = msg.getAllReceiver(); it.hasNext(); ) {
            names.add(((AID) it.next()).getLocalName());
        }
        return String.join(", ", names);
    }

    /** A one-line summary of the content; never throws. */
    static String summarize(String content) {
        if (content == null || content.isBlank()) {
            return "";
        }
        String[] lines = content.strip().split("\\R");
        String summary;
        try {
            if (lines[0].startsWith("request_id,") && lines.length >= 2) {
                summary = trip(lines);
            } else if (RankedPlan.isPlanLine(lines[0])) {
                summary = ranking(lines);
            } else if (lines[0].contains("=")) {
                summary = fields(MessageFields.read(lines[0]));
            } else {
                summary = lines[0] + (lines.length > 1 ? " ..." : "");
            }
        } catch (RuntimeException e) {
            summary = lines[0];
        }
        return summary.length() > MAX_SUMMARY ? summary.substring(0, MAX_SUMMARY - 3) + "..." : summary;
    }

    /** A trip request (CFP, REQUEST), possibly followed by the offers sent to the Recommender. */
    private static String trip(String[] lines) {
        TripRequest t = TripRequestCsv.fromMessageContent(lines[0] + "\n" + lines[1]);
        String s = "trip " + t.origin() + " -> " + t.destination() + ", " + t.nights() + " night(s), "
                + t.priority() + ", negotiation " + (t.negotiationEnabled() ? "on" : "off");
        int offers = lines.length - 2;
        return offers > 0 ? s + " + " + offers + " offer(s) to rank" : s;
    }

    /** The Recommender's ranked plans. */
    private static String ranking(String[] lines) {
        int plans = 0;
        for (String l : lines) {
            if (RankedPlan.isPlanLine(l)) {
                plans++;
            }
        }
        RankedPlan best = RankedPlan.parse(lines[0]);
        return plans + " ranked plan(s), best: " + best.toLine().replace("rank=1;", "") + " + ranking text";
    }

    /** key=value content: offers, negotiation prices, the chosen plan. */
    private static String fields(Map<String, String> f) {
        List<String> parts = new ArrayList<>();
        if (f.containsKey("price")) {
            parts.add("price " + f.get("price") + " EUR");
        }
        if (f.containsKey("round")) {
            parts.add("round " + f.get("round"));
        }
        if (f.containsKey("desc")) {
            parts.add(f.get("desc"));
        }
        return parts.isEmpty() ? MessageFields.write(f) : String.join(", ", parts);
    }
}
