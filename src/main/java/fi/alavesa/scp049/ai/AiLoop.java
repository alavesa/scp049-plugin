package fi.alavesa.scp049.ai;

import fi.alavesa.scp049.Scp049Plugin;
import fi.alavesa.scp049.config.Settings;
import fi.alavesa.scp049.entity.Scp049;
import fi.alavesa.scp049.entity.Sight;
import org.bukkit.Bukkit;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The AI loop of SCP-049: sensor message -> Gemini -> commands -> wait until they have been walked -> next sensor message.
 * One request is in flight at a time; a response that arrives after the loop was stopped is dropped.
 * <p>
 * Steps: after the commands were accepted the loop waits until the movement queue is empty (at most ai.max-queue-wait-seconds),
 * then ai.min-step-delay-ms, then sends the next message. Server thread only; the HTTP work is on {@link GeminiClient}'s threads.
 */
public final class AiLoop {

    private enum State { STOPPED, SEND, WAIT_RESPONSE, WAIT_QUEUE, DELAY }

    private final Scp049Plugin plugin;
    private final GeminiClient client;
    private final Deque<Turn> history = new ArrayDeque<>();
    private final Deque<String> recent = new ArrayDeque<>();
    private State state = State.STOPPED;
    private BukkitTask task;
    private int generation;
    private long waitUntil;
    private boolean first;
    private long lastLatencyMillis = -1;
    private long lastErrorLog;

    public AiLoop(Scp049Plugin plugin, GeminiClient client) {
        this.plugin = plugin;
        this.client = client;
    }

    /** Starts the loop for the SCP-049 that was just spawned. */
    public void start() {
        stop();
        if (plugin.settings().effectiveApiKey().isEmpty()) {
            plugin.getLogger().severe("The AI loop cannot start: no Gemini API key. Set gemini.api-key in config.yml (or the environment variable GEMINI_API_KEY) and /049 despawn + /049 spawn again.");
            return;
        }
        generation++;
        first = true;
        history.clear();
        state = State.SEND;
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
    }

    /** Stops the loop; an answer still on its way is dropped. */
    public void stop() {
        generation++;
        state = State.STOPPED;
        if (task != null) task.cancel();
        task = null;
    }

    public boolean running() { return state != State.STOPPED; }

    public long lastLatencyMillis() { return lastLatencyMillis; }

    /** The last accepted/rejected commands, newest last ("+ /049 ..." / "- line [reason]"), at most 5. */
    public List<String> recent() { return new ArrayList<>(recent); }

    private void note(String entry) {
        recent.addLast(entry);
        while (recent.size() > 5) recent.removeFirst();
    }

    private void tick() {
        Scp049 scp = plugin.actors().scp();
        if (scp == null) { stop(); return; }
        Settings s = plugin.settings();
        switch (state) {
            case SEND -> send(scp, s);
            case WAIT_QUEUE -> {
                if (scp.queueIdle() || System.currentTimeMillis() >= waitUntil) {
                    state = State.DELAY;
                    waitUntil = System.currentTimeMillis() + s.minStepDelayMs;
                }
            }
            case DELAY -> { if (System.currentTimeMillis() >= waitUntil) state = State.SEND; }
            default -> { }
        }
    }

    private void send(Scp049 scp, Settings s) {
        String message = first ? "SPAWNED" : sensor(scp, s);
        first = false;
        history.addLast(new Turn("user", message));
        while (history.size() > s.historyTurns * 2) history.removeFirst();
        while (!history.isEmpty() && !history.peekFirst().role().equals("user")) history.removeFirst();
        state = State.WAIT_RESPONSE;
        int mine = generation;
        if (s.debug) plugin.getLogger().info("[debug] AI <- " + message);
        client.generate(plugin.prompts().prompt(), new ArrayList<>(history)).thenAccept(result ->
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (mine != generation) return;                        // despawned meanwhile
                handle(result);
            }));
    }

    /** The one-line sensor message: events since the last step, then what is in sight. */
    String sensor(Scp049 scp, Settings s) {
        StringBuilder out = new StringBuilder();
        Set<String> events = scp.takeEvents();
        for (String e : events) out.append(e).append(' ');
        Sight.Seen seen = Sight.look(scp, s);
        if (seen == null) out.append("NOTHING");
        else if (!s.sensorDetails) out.append("PLAYER_SEEN");
        else out.append(String.format(Locale.ROOT, "PLAYER_SEEN distance=%.1f angle=%d", seen.distance(), Math.round(seen.angle())));
        return out.toString();
    }

    private void handle(GeminiResult result) {
        Scp049 scp = plugin.actors().scp();
        Settings s = plugin.settings();
        if (scp == null) { stop(); return; }
        lastLatencyMillis = result.millis();
        if (!result.ok()) {
            history.pollLast();                                       // the unanswered message
            long now = System.currentTimeMillis();
            if (now - lastErrorLog > 10_000) {
                plugin.getLogger().severe("Gemini request failed: " + result.error());
                lastErrorLog = now;
            }
            state = State.DELAY;
            waitUntil = now + 5_000;
            return;
        }
        CommandParser.Result parsed = CommandParser.parse(result.text(), s);
        StringBuilder record = new StringBuilder();
        for (Command c : parsed.accepted()) {
            note("+ " + c.text());
            record.append(c.text()).append('\n');
            if (s.debug) plugin.getLogger().info("[debug] AI accepted: " + c.text());
            scp.execute(c);
        }
        for (String r : parsed.rejected()) {
            note("- " + r);
            plugin.getLogger().warning("AI command rejected: " + r);
        }
        history.addLast(new Turn("model", record.length() == 0 ? "(no command)" : record.toString().strip()));
        state = State.WAIT_QUEUE;
        waitUntil = System.currentTimeMillis() + s.maxQueueWaitSeconds * 1000L;
    }
}
