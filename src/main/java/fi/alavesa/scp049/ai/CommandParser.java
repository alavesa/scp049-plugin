package fi.alavesa.scp049.ai;

import fi.alavesa.scp049.config.Settings;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The whitelist for everything the AI says. Only the lines of the /049 language are accepted - movement (walk_forward,
 * walk_backwards, walk_left, walk_right, rotate, jump), speed, say, sound, stop - with or without a leading slash and
 * with or without "049", in any case. Every number is validated and clamped. Anything else is rejected (and counted by
 * the caller); the AI's text can never become a server command because it is turned into {@link Command} objects here
 * and executed through the plugin's own API, never dispatched.
 */
public final class CommandParser {

    /** @param accepted valid commands, in order; @param rejected the lines that were refused, each with the reason */
    public record Result(List<Command> accepted, List<String> rejected) { }

    private static final String NUMBER = "([+-]?\\d+(?:\\.\\d+)?)";
    private static final Pattern LINE = Pattern.compile(
        "^/?(?:049\\s+)?(?:"
            + "movement\\s+(walk_forward|walk_backwards|walk_left|walk_right)\\s+" + NUMBER
            + "|movement\\s+rotate\\s+" + NUMBER
            + "|movement\\s+(jump)"
            + "|speed\\s+" + NUMBER
            + "|say\\s+(.+)"
            + "|sound\\s+(idle|spotted|chase|lost|search|cure)"
            + "|(stop)"
            + ")\\s*$", Pattern.CASE_INSENSITIVE);

    private CommandParser() { }

    /** Parses a whole answer: fenced code blocks are unwrapped, blank lines skipped, at most max-commands-per-response accepted. */
    public static Result parse(String text, Settings s) {
        List<Command> accepted = new ArrayList<>();
        List<String> rejected = new ArrayList<>();
        for (String raw : text.split("\\R")) {
            String line = raw.strip();
            if (line.isEmpty() || line.startsWith("```")) continue;
            if (accepted.size() >= s.maxCommands) {
                rejected.add(line + "  [over ai.max-commands-per-response]");
                continue;
            }
            try {
                accepted.add(parseLine(line, s, s.aiMaxSpeed));
            } catch (IllegalArgumentException e) {
                rejected.add(line + "  [" + e.getMessage() + "]");
            }
        }
        return new Result(accepted, rejected);
    }

    /**
     * Parses one line.
     *
     * @param maxSpeed the highest speed accepted (ai.max-speed for the AI, 1.0 for a person)
     * @throws IllegalArgumentException with the reason when the line is not an accepted command
     */
    public static Command parseLine(String line, Settings s, double maxSpeed) {
        Matcher m = LINE.matcher(line.strip());
        if (!m.matches()) throw new IllegalArgumentException("not a /049 command");
        if (m.group(1) != null) {
            String name = m.group(1).toLowerCase(Locale.ROOT);
            double blocks = clamp(Double.parseDouble(m.group(2)), 0.1, 16);
            double offset = switch (name) {
                case "walk_forward" -> 0;
                case "walk_backwards" -> 180;
                case "walk_left" -> -90;
                default -> 90;
            };
            return new Command.Walk(name, offset, blocks);
        }
        if (m.group(3) != null) return new Command.Rotate(clamp(Double.parseDouble(m.group(3)), -360, 360));
        if (m.group(4) != null) return new Command.Jump();
        if (m.group(5) != null) return new Command.Speed(clamp(Double.parseDouble(m.group(5)), 0.1, maxSpeed));
        if (m.group(6) != null) {
            String text = clean(m.group(6));
            if (text.isEmpty()) throw new IllegalArgumentException("say has no text");
            if (text.length() > s.maxSayLength) throw new IllegalArgumentException("say text is longer than ai.max-say-length (" + s.maxSayLength + ")");
            return new Command.Say(text);
        }
        if (m.group(7) != null) return new Command.Sound(m.group(7).toLowerCase(Locale.ROOT));
        return new Command.Stop();
    }

    private static String clean(String text) {
        String t = text.replaceAll("[\\p{Cntrl}]", " ").replaceAll("\\s+", " ").strip();
        if (t.length() >= 2 && (t.startsWith("\"") && t.endsWith("\"") || t.startsWith("'") && t.endsWith("'"))) t = t.substring(1, t.length() - 1).strip();
        return t;
    }

    private static double clamp(double v, double lo, double hi) { return Math.max(lo, Math.min(hi, v)); }
}
