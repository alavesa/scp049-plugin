package fi.alavesa.scp049.render;

import fi.alavesa.scp049.bbmodel.BbModel;
import fi.alavesa.scp049.bbmodel.BbModel.Animation;
import fi.alavesa.scp049.bbmodel.Pose;
import fi.alavesa.scp049.bbmodel.Sampler;

/**
 * Plays one animation at a time on a model and crossfades between animations. Pure: no Bukkit, driven by
 * {@link #advance(double)}.
 */
public final class AnimationPlayer {

    private final BbModel model;
    private final double fadeSeconds;
    private Animation current, previous;
    private double currentTime, previousTime, fade, speed = 1;
    private final Pose[] blended, scratch;

    /** @param crossfadeTicks how long the old animation fades out when another one starts */
    public AnimationPlayer(BbModel model, int crossfadeTicks) {
        this.model = model;
        this.fadeSeconds = crossfadeTicks / 20.0;
        this.blended = Pose.rest(model);
        this.scratch = Pose.rest(model);
    }

    /**
     * Plays {@code name} (matched case-insensitively). A different animation is crossfaded in; the same one keeps running
     * unless {@code restart}. A model without that animation plays nothing (the rest pose).
     */
    public void play(String name, boolean restart) {
        Animation next = model.animation(name);
        if (next == current && !restart) return;
        if (fadeSeconds > 0 && current != null) {
            previous = current;
            previousTime = currentTime;
            fade = 0;
        } else {
            previous = null;
        }
        current = next;
        currentTime = 0;
    }

    /** Playback speed of the current animation (1 = as authored). */
    public void setSpeed(double speed) { this.speed = Math.max(0, speed); }

    public Animation current() { return current; }

    public String currentName() { return current == null ? "" : current.name; }

    /** True when the current animation does not loop and has run to its end. */
    public boolean finished() { return current != null && Sampler.finished(current, currentTime); }

    /** Seconds the current animation has been playing (at its own speed). */
    public double time() { return currentTime; }

    public void advance(double dt) {
        currentTime += dt * speed;
        if (previous != null) {
            previousTime += dt;
            fade += dt;
            if (fade >= fadeSeconds) previous = null;
        }
    }

    /** The bones' poses now, blended with the animation being faded out. The returned array is reused by the next call. */
    public Pose[] pose() {
        Sampler.sample(model, current, currentTime, blended);
        if (previous != null) {
            Sampler.sample(model, previous, previousTime, scratch);
            double w = Math.min(1, fade / fadeSeconds);          // 0 = still the old pose
            for (int i = 0; i < blended.length; i++) {
                scratch[i].lerp(blended[i], w);
                copy(scratch[i], blended[i]);
            }
        }
        return blended;
    }

    private static void copy(Pose from, Pose to) {
        System.arraycopy(from.position, 0, to.position, 0, 3);
        System.arraycopy(from.rotation, 0, to.rotation, 0, 3);
        System.arraycopy(from.scale, 0, to.scale, 0, 3);
    }
}
