package fi.alavesa.scp049.entity;

import fi.alavesa.scp049.Scp049Plugin;
import fi.alavesa.scp049.bbmodel.BbModel;
import fi.alavesa.scp049.config.Settings;
import fi.alavesa.scp049.render.AnimationPlayer;
import fi.alavesa.scp049.render.ModelRig;
import org.bukkit.Location;
import org.bukkit.entity.Zombie;
import org.joml.Vector3d;

import java.util.UUID;

/**
 * Something with a body, a model and a way of walking: the shared part of SCP-049 and the zombies. Subclasses add the
 * behaviour in {@link #behave()}; everything else - physics, turning, animation choice, rendering - happens here.
 * <p>
 * The three animations are matched by name (case-insensitive): {@code idle} when standing still, {@code walk} while
 * moving (playback speed = current speed / animation.walk-reference-speed) and {@code attack} on an attack.
 * <p>
 * Server thread only.
 */
public abstract class Actor {

    protected final Scp049Plugin plugin;
    protected final String id = UUID.randomUUID().toString();
    protected final Zombie body;
    protected final MovementController move;
    protected ModelRig rig;
    protected AnimationPlayer anim;
    private int attackTicksLeft;
    private long age;
    private boolean modelMissingLogged;
    private Location lastKnown;
    private int invalidTicks;
    private BbModel model;

    protected Actor(Scp049Plugin plugin, Location at, BbModel model, boolean invulnerable, double health, boolean autoJump, boolean autoSidestep) {
        this.plugin = plugin;
        this.body = Body.spawn(plugin, at, invulnerable, health, id);
        this.move = new MovementController(plugin.settings(), body, autoJump, autoSidestep);
        if (plugin.settings().debug) plugin.getLogger().info("[debug] body of the " + kind() + ": valid=" + body.isValid() + " dead=" + body.isDead() + " health=" + body.getHealth() + " at " + body.getLocation().toVector() + " scale=" + body.getAttribute(org.bukkit.attribute.Attribute.SCALE).getValue());
        setModel(model);
    }

    // ------------------------------------------------------------------ model

    /** (Re)creates the displays from {@code model}; null = no model could be loaded (reported once, the body still works). */
    public final void setModel(BbModel model) {
        if (rig != null) rig.remove();
        rig = null;
        anim = null;
        this.model = model;
        if (model == null) {
            if (!modelMissingLogged) {
                plugin.getLogger().severe("No model for the " + kind() + " at " + body.getLocation().toVector() + ": the model failed to load (see the earlier error). The body exists but nothing is drawn.");
                modelMissingLogged = true;
            }
            return;
        }
        modelMissingLogged = false;
        rig = new ModelRig(plugin, model, plugin.settings());
        rig.spawn(body.getLocation());
        anim = new AnimationPlayer(model, plugin.settings().crossfadeTicks);
        anim.play("idle", true);
    }

    /** "SCP-049" or "zombie", for messages. */
    public abstract String kind();

    // ------------------------------------------------------------------ access

    public final Zombie body() { return body; }

    public final boolean alive() { return body.isValid(); }

    /**
     * True when the body is really gone (dead, or not valid for three seconds on end). A body is briefly not valid after
     * it is spawned into a chunk that has not started ticking yet, so one invalid tick is not a loss.
     */
    public final boolean lost() { return body.isDead() || invalidTicks > 60; }

    public final Location location() { return body.getLocation(); }

    /** Where the body was last seen alive. */
    public final Location lastKnown() { return lastKnown == null ? body.getLocation() : lastKnown; }

    public final MovementController movement() { return move; }

    public final String id() { return id; }

    public final String animationName() { return anim == null ? "" : anim.currentName(); }

    /** Where the head looks from: the model's {@code eye} locator, else {@code head}, else 90% of the hitbox height. */
    public final Location eye() {
        Location feet = body.getLocation();
        if (rig != null) {
            Vector3d v = rig.locatorOffset("eye");
            if (v == null) v = rig.locatorOffset("head");
            if (v != null) return feet.add(v.x, v.y, v.z);
        }
        return feet.add(0, plugin.settings().hitboxHeight * 0.9, 0);
    }

    // ------------------------------------------------------------------ tick

    /** Called every server tick by the {@link ActorManager}. */
    public final void tick() {
        age++;
        if (!body.isValid()) {
            invalidTicks++;
            return;
        }
        invalidTicks = 0;
        lastKnown = body.getLocation();
        if (age % 20 == 0 && rig != null && !rig.intact()) {
            plugin.getLogger().warning("A display entity of the " + kind() + " was removed by something else; the model is being rebuilt.");
            setModel(model);
        }
        move.tick();
        behave();
        animate();
        if (rig != null && age % plugin.settings().updateInterval == 0) rig.update(body.getLocation(), (float) move.yaw(), anim.pose());
    }

    /** The behaviour: decide where to go and whether to attack. Runs after the physics step. */
    protected abstract void behave();

    private void animate() {
        if (anim == null) return;
        if (attackTicksLeft > 0) {
            attackTicksLeft--;
            if (attackTicksLeft == 0) anim.play(moving() ? "walk" : "idle", false);
        } else if (moving()) {
            anim.play("walk", false);
            anim.setSpeed(move.currentSpeed() / plugin.settings().walkReferenceSpeed);
        } else {
            anim.play("idle", false);
        }
        if (attackTicksLeft > 0 || !moving()) anim.setSpeed(1);
        anim.advance(0.05);
    }

    private boolean walking;

    /** Walking: with hysteresis, so the animation does not flicker around the threshold. */
    private boolean moving() {
        double bps = move.currentSpeed() * plugin.settings().maxBlocksPerSecond;
        walking = walking ? bps > 0.08 : bps > 0.3;
        return walking;
    }

    /** Plays the attack animation once. */
    protected final void playAttack() {
        if (anim == null) return;
        anim.play("attack", true);
        anim.setSpeed(1);
        var a = anim.current();
        attackTicksLeft = a == null ? 0 : Settings.ticks(a.length + a.startDelay);
    }

    public final boolean attacking() { return attackTicksLeft > 0; }

    /** Removes the body and the model. */
    public void remove() {
        move.closeAllDoors();
        if (rig != null) rig.remove();
        rig = null;
        if (body.isValid()) body.remove();
    }
}
