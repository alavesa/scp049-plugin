package fi.alavesa.scp049.ai;

/** One validated command of the /049 language. The parser clamps every number before it builds one of these. */
public sealed interface Command {

    /** Walk {@code blocks} in a direction relative to where SCP-049 faces: 0 = forward, 180 = backwards, -90 = left, 90 = right. */
    record Walk(String name, double offsetDegrees, double blocks) implements Command { }

    /** Turn by this many degrees; positive = right (clockwise from above). */
    record Rotate(double degrees) implements Command { }

    record Jump() implements Command { }

    /** 0.1 to 1.0. */
    record Speed(double value) implements Command { }

    record Say(String text) implements Command { }

    /** idle, spotted, chase, lost, search or cure. */
    record Sound(String name) implements Command { }

    record Stop() implements Command { }

    /** The command as the AI would write it (for logs and the history). */
    default String text() {
        return switch (this) {
            case Walk w -> "/049 movement " + w.name() + " " + fmt(w.blocks());
            case Rotate r -> "/049 movement rotate " + fmt(r.degrees());
            case Jump j -> "/049 movement jump";
            case Speed s -> "/049 speed " + fmt(s.value());
            case Say s -> "/049 say " + s.text();
            case Sound s -> "/049 sound " + s.name();
            case Stop s -> "/049 stop";
        };
    }

    private static String fmt(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.format(java.util.Locale.ROOT, "%.2f", v).replaceAll("0+$", "");
    }
}
