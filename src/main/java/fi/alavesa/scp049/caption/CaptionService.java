package fi.alavesa.scp049.caption;

import fi.alavesa.scp049.Scp049Plugin;
import fi.alavesa.scp049.config.Settings;
import fi.alavesa.scp049.voice.Pronouncer;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * SCP-049's captions: a box of text just above the hotbar, typed out letter by letter as if it were speaking, with its
 * voice played phoneme by phoneme at the same time. The same design as SCP-079's captions.
 * <p>
 * A caption is a boss bar per player. Its name is the whole caption, laid out by {@link CaptionText}; the pack's text
 * shader moves it from the top of the screen to above the hotbar and the pack blanks the blue bar graphic. A reply longer
 * than the box scrolls up line by line while it is typed. A line that arrives while another is still being said waits
 * its turn (at most {@link #MAX_WAITING} lines per player).
 * <p>
 * Main thread only. The ticking task runs only while somebody has a caption.
 */
public final class CaptionService {

    /** Lines that may wait behind the one being said; further ones are dropped, oldest first. */
    static final int MAX_WAITING = 4;
    /** A player this much further away than the caption range stops seeing (and hearing) it. */
    private static final double RANGE_MARGIN = 1.0;

    private static final class State {
        BossBar bar;
        List<String> lines = List.of();
        int length;
        /** Characters shown so far (fractional: characters-per-tick need not be whole). */
        double revealed;
        int holdLeft;
        Supplier<Location> source;
        final Deque<Pronouncer.Step> voice = new ArrayDeque<>();
        int voiceWait;
        float wordPitch = 1f;
        final Deque<Waiting> waiting = new ArrayDeque<>();
    }

    private record Waiting(String text, Supplier<Location> source) { }

    private final Random random = new Random();
    private final Scp049Plugin plugin;
    private final Map<UUID, State> states = new HashMap<>();
    private BukkitTask task;

    public CaptionService(Scp049Plugin plugin) { this.plugin = plugin; }

    /**
     * Types {@code text} out for the player; it waits when something is being said. A player who is not within
     * captions.range of {@code source} by the time it is their turn simply does not get it.
     */
    public void say(Player player, String text, Supplier<Location> source) {
        State state = states.computeIfAbsent(player.getUniqueId(), id -> new State());
        if (!state.lines.isEmpty()) {
            state.waiting.addLast(new Waiting(text, source));
            while (state.waiting.size() > MAX_WAITING) state.waiting.removeFirst();
            return;
        }
        start(player, state, text, source);
    }

    private void start(Player player, State state, String text, Supplier<Location> source) {
        List<String> lines = CaptionText.wrap(text);
        if (lines.isEmpty()) return;
        Settings s = plugin.settings();
        state.source = source;
        state.voice.clear();
        state.voiceWait = 0;
        if (s.ttsEnabled) {
            try {
                state.voice.addAll(plugin.voice().steps(text));
            } catch (RuntimeException e) {
                // a voice failure never costs the caption (or the AI loop)
                plugin.getLogger().severe("Text-to-speech failed for '" + text + "': " + e.getMessage());
            }
        }
        state.lines = lines;
        state.revealed = 0;
        state.length = 0;
        for (String line : lines) state.length += line.length();
        // the hold starts when everything has been typed; it is measured on what is then in the box
        int visible = 0;
        for (int i = Math.max(0, lines.size() - CaptionText.MAX_LINES); i < lines.size(); i++) visible += lines.get(i).length();
        state.holdLeft = (int) Math.min(s.holdMaxTicks, s.holdBaseTicks + visible * s.holdTicksPerChar);
        show(player, state, CaptionText.scrolling(lines, 0, CaptionText.PALETTE_TEXT));
        ensureTask();
    }

    /** Removes the player's caption (and stops the voice) at once. */
    public void clear(Player player) {
        State state = states.remove(player.getUniqueId());
        if (state != null && state.bar != null) player.hideBossBar(state.bar);
    }

    public void clearAll() {
        for (Map.Entry<UUID, State> entry : states.entrySet()) {
            Player player = Bukkit.getPlayer(entry.getKey());
            if (player != null && entry.getValue().bar != null) player.hideBossBar(entry.getValue().bar);
        }
        states.clear();
        if (task != null) task.cancel();
        task = null;
    }

    private void show(Player player, State state, Component name) {
        if (state.bar == null) {
            // BLUE: the bar graphic the pack blanks (no vanilla mob has a blue bar). Progress 0: nothing to fill.
            state.bar = BossBar.bossBar(name, 0f, BossBar.Color.BLUE, BossBar.Overlay.PROGRESS);
            player.showBossBar(state.bar);
        } else if (!state.bar.name().equals(name)) {
            state.bar.name(name);
        }
    }

    private void ensureTask() {
        if (task == null) task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
    }

    private boolean outOfRange(Player player, Location source) {
        if (source == null || source.getWorld() != player.getWorld()) return true;
        double range = plugin.settings().captionRange + RANGE_MARGIN;
        return player.getLocation().distanceSquared(source) > range * range;
    }

    /** Plays the next phoneme of the voice when its turn has come. Only this player hears it, from SCP-049. */
    private void speakStep(Player player, State state, Location at) {
        if (state.voice.isEmpty()) return;
        if (state.voiceWait > 0) {
            state.voiceWait--;
            return;
        }
        Settings cfg = plugin.settings();
        Pronouncer.Step step = state.voice.poll();
        state.voiceWait = step.ticks() - 1;
        if (step.phoneme() == null) {
            // a pause: the next word gets its own slightly different pitch
            state.wordPitch = 1f + (random.nextFloat() * 2 - 1) * cfg.ttsPitchVariation;
            return;
        }
        float pitch = cfg.ttsPitch * state.wordPitch;
        if (random.nextDouble() < cfg.ttsGlitch) pitch *= random.nextBoolean() ? 0.8f : 1.25f;
        player.playSound(Sound.sound(Key.key(Settings.NAMESPACE, "voice." + step.phoneme()), Sound.Source.VOICE, cfg.ttsVolume,
            Math.max(0.5f, Math.min(2f, pitch))), at.getX(), at.getY() + 1.6, at.getZ());
    }

    private void tick() {
        double speed = plugin.settings().charsPerTick;
        for (Iterator<Map.Entry<UUID, State>> it = states.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<UUID, State> entry = it.next();
            State state = entry.getValue();
            Player player = Bukkit.getPlayer(entry.getKey());
            if (player == null) { it.remove(); continue; }
            Location at = state.source == null ? null : state.source.get();

            if (state.lines.isEmpty() || outOfRange(player, at)) {
                // done, or walked away (or SCP-049 is gone): the words are only for the people near it
                if (state.bar != null) player.hideBossBar(state.bar);
                it.remove();
                continue;
            }
            speakStep(player, state, at);
            if (state.revealed < state.length) {
                state.revealed = Math.min(state.length, state.revealed + speed);
                show(player, state, CaptionText.scrolling(state.lines, (int) state.revealed, CaptionText.PALETTE_TEXT));
            } else if (--state.holdLeft <= 0 && state.voice.isEmpty()) {
                // the text stays up until the voice has finished as well; then the next waiting line, if any
                Waiting next = state.waiting.poll();
                if (next != null) {
                    start(player, state, next.text(), next.source());
                } else {
                    if (state.bar != null) player.hideBossBar(state.bar);
                    it.remove();
                }
            }
        }
        if (states.isEmpty() && task != null) {
            task.cancel();
            task = null;
        }
    }
}
