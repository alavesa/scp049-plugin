package fi.alavesa.scp049.entity;

import fi.alavesa.scp049.Scp049Plugin;
import fi.alavesa.scp049.ai.Command;
import fi.alavesa.scp049.config.Settings;
import org.bukkit.Location;
import org.bukkit.entity.Player;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * SCP-049, the Plague Doctor. Cannot die. Its walking is driven by a queue of commands (from the AI, or by hand with
 * {@code /049 movement}); its attack - the "cure" - runs by itself every tick, whatever the AI does.
 * <p>
 * {@code speed}, {@code say}, {@code sound} and {@code stop} act at once; the movements run one after another.
 * Server thread only.
 */
public final class Scp049 extends Actor {

    private abstract static class Task {
        boolean started;
        /** Called once before the first tick. */
        void start() { }
        /** @return true when the task is finished */
        abstract boolean tick();
    }

    private final Deque<Task> queue = new ArrayDeque<>();
    private final Set<String> events = new LinkedHashSet<>();
    private final Map<UUID, Long> grace = new HashMap<>();
    private double speed = 0.3;
    private long nextAttackMillis;
    private Location lastSolid;
    private int safeTicks;

    public Scp049(Scp049Plugin plugin, Location at, fi.alavesa.scp049.bbmodel.BbModel model) {
        super(plugin, at, model, true, 20, false, false);
        lastSolid = at.clone();
    }

    /** A replacement body at the old one's place that keeps its state (it was lost: removed by something else). */
    public Scp049(Scp049Plugin plugin, Location at, fi.alavesa.scp049.bbmodel.BbModel model, Scp049 previous) {
        this(plugin, at, model);
        this.speed = previous.speed;
        this.grace.putAll(previous.grace);
        this.events.addAll(previous.events);
        this.nextAttackMillis = previous.nextAttackMillis;
    }

    @Override
    public String kind() { return "SCP-049"; }

    // ------------------------------------------------------------------ commands

    public double speed() { return speed; }

    public int queueSize() { return queue.size(); }

    /** True when nothing is running or waiting. */
    public boolean queueIdle() { return queue.isEmpty(); }

    /** Events (BLOCKED, CURED) since the last call, in order; clears them. */
    public Set<String> takeEvents() {
        Set<String> out = new LinkedHashSet<>(events);
        events.clear();
        return out;
    }

    /** Runs a validated command: immediate ones now, movements queued. */
    public void execute(Command command) {
        switch (command) {
            case Command.Speed c -> speed = c.value();
            case Command.Say c -> plugin.speech().say(this, c.text());
            case Command.Sound c -> plugin.sounds().play(this, c.name());
            case Command.Stop c -> {
                queue.clear();
                move.stop();
            }
            case Command.Walk c -> queue.add(new WalkTask(c.offsetDegrees(), c.blocks()));
            case Command.Rotate c -> queue.add(new RotateTask(c.degrees()));
            case Command.Jump c -> queue.add(new JumpTask());
        }
    }

    private final class WalkTask extends Task {
        private final double offset, blocks;
        private double heading;
        private Location from;

        WalkTask(double offset, double blocks) { this.offset = offset; this.blocks = blocks; }

        @Override void start() {
            heading = move.targetYaw() + offset;
            from = body.getLocation();
            move.clearBlocked();
            if (offset == 0) move.setTargetYaw(heading);
        }

        @Override boolean tick() {
            if (move.frozen()) return false;
            Location now = body.getLocation();
            double done = Targeting.flat(from, now);
            if (done >= blocks - 0.02) {
                move.stop();
                return true;
            }
            if (move.blocked()) {
                move.stop();
                events.add("BLOCKED");
                return true;
            }
            move.walk(heading, speed, blocks - done);
            return false;
        }
    }

    private final class RotateTask extends Task {
        private final double degrees;

        RotateTask(double degrees) { this.degrees = degrees; }

        @Override void start() { move.stop(); move.setTargetYaw(move.targetYaw() + degrees); }

        @Override boolean tick() { return !move.turning(); }
    }

    private final class JumpTask extends Task {
        private int ticks;
        private boolean jumped;

        @Override boolean tick() {
            ticks++;
            if (!jumped) {
                jumped = move.jump();
                return ticks > 20;
            }
            return ticks > 4 && move.onGround();
        }
    }

    // ------------------------------------------------------------------ behaviour

    @Override
    protected void behave() {
        guardVoid();
        if (!move.frozen()) runQueue();
        attackSystem();
    }

    private void runQueue() {
        Task task = queue.peek();
        if (task == null) {
            move.stop();
            return;
        }
        if (!task.started) {
            task.started = true;
            task.start();
        }
        if (task.tick()) queue.poll();
    }

    /** SCP-049 cannot fall out of the world: below the world it is put back on the last solid ground it stood on. */
    private void guardVoid() {
        Location now = body.getLocation();
        if (now.getY() < now.getWorld().getMinHeight() + 2) {
            plugin.getLogger().warning("SCP-049 fell out of the world at " + now.toVector() + "; it was put back at " + lastSolid.toVector());
            body.teleport(lastSolid);
            body.setVelocity(new org.bukkit.util.Vector());
            return;
        }
        if (body.isOnGround() && ++safeTicks >= 10) {
            safeTicks = 0;
            lastSolid = now;
        }
    }

    /** The cure: the nearest valid player in reach, in sight and not protected is killed at once. */
    private void attackSystem() {
        Settings s = plugin.settings();
        long nowMillis = System.currentTimeMillis();
        if (nowMillis < nextAttackMillis || move.frozen()) return;
        grace.values().removeIf(until -> until < nowMillis);
        Location feet = body.getLocation();
        Location eye = eye();
        Player best = null;
        double bestDistance = Double.MAX_VALUE;
        for (Player p : feet.getWorld().getPlayers()) {
            if (!Targeting.valid(p) || grace.containsKey(p.getUniqueId())) continue;
            Location at = p.getLocation();
            double flat = Targeting.flat(feet, at);
            if (flat > s.attackRange || flat >= bestDistance) continue;
            double dy = at.getY() - feet.getY();
            if (dy < -1.8 || dy > s.hitboxHeight) continue;
            if (!Targeting.lineOfSight(eye, p.getEyeLocation())) continue;
            if (nearRespawn(p, feet, s)) continue;
            best = p;
            bestDistance = flat;
        }
        if (best != null) cure(best, nowMillis);
    }

    private boolean nearRespawn(Player p, Location feet, Settings s) {
        if (s.spawnProtectionRadius <= 0) return false;
        Location respawn = p.getRespawnLocation();
        if (respawn == null) respawn = p.getWorld().getSpawnLocation();
        return respawn.getWorld() == feet.getWorld() && respawn.distanceSquared(feet) <= s.spawnProtectionRadius * s.spawnProtectionRadius;
    }

    private void cure(Player p, long nowMillis) {
        Settings s = plugin.settings();
        nextAttackMillis = nowMillis + (long) (s.attackCooldown * 1000);
        grace.put(p.getUniqueId(), nowMillis + (long) (s.graceSeconds * 1000));
        queue.clear();
        move.stop();
        move.setTargetYaw(Targeting.yawTo(body.getLocation(), p.getLocation()));
        move.freeze(Settings.ticks(s.freezeSeconds));
        playAttack();
        plugin.sounds().play(this, "cure");
        events.add("CURED");
        plugin.actors().beginCure(p);
        p.setHealth(0);
    }
}
