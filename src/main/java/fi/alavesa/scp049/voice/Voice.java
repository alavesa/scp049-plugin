package fi.alavesa.scp049.voice;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * SCP-049's voice: text -> phonemes ({@link Pronouncer}, CMU Pronouncing Dictionary) -> one short sound per phoneme from
 * the pack, played by the captions while they are typed. The same engine as SCP-079's voice. Plans for recently said
 * lines are kept (the AI repeats itself a lot).
 */
public final class Voice {

    private static final int CACHE_LINES = 64;

    private volatile Pronouncer pronouncer;
    private final Map<String, List<Pronouncer.Step>> cache = new LinkedHashMap<>(16, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, List<Pronouncer.Step>> eldest) { return size() > CACHE_LINES; }
    };

    /** Installs the dictionary once it has been read (it takes about a second: read it off the server thread). */
    public void install(Pronouncer pronouncer) { this.pronouncer = pronouncer; }

    public boolean ready() { return pronouncer != null; }

    /** @throws IllegalStateException when the dictionary has not been loaded */
    public synchronized List<Pronouncer.Step> steps(String text) {
        Pronouncer p = pronouncer;
        if (p == null) throw new IllegalStateException("the pronunciation dictionary is not loaded (see the earlier error)");
        return cache.computeIfAbsent(text, p::steps);
    }
}
