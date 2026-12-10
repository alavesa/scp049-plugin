package fi.alavesa.scp049.bbmodel;

import fi.alavesa.scp049.bbmodel.BbModel.Animation;
import fi.alavesa.scp049.bbmodel.BbModel.Bone;
import fi.alavesa.scp049.bbmodel.BbModel.Channels;
import fi.alavesa.scp049.bbmodel.BbModel.Interpolation;
import fi.alavesa.scp049.bbmodel.BbModel.Keyframe;
import fi.alavesa.scp049.bbmodel.BbModel.Loop;

import java.util.List;
import java.util.Map;

/** Evaluates animations: the time mapping (delays, loops) and the keyframe interpolation of Blockbench. */
public final class Sampler {

    private Sampler() { }

    /**
     * Maps the time since the animation started to the time inside it.
     *
     * @return seconds inside the animation, or -1 while it is not playing (before its start delay, or in the pause between two loops)
     */
    public static double localTime(Animation anim, double elapsed) {
        double t = elapsed - anim.startDelay;
        if (t < 0) return -1;
        return switch (anim.loop) {
            case LOOP -> {
                double r = t % (anim.length + anim.loopDelay);
                yield r > anim.length ? -1 : r;
            }
            case HOLD, ONCE -> Math.min(t, anim.length);
        };
    }

    /** True when a play-once animation has run to its end after {@code elapsed} seconds. */
    public static boolean finished(Animation anim, double elapsed) {
        return anim.loop != Loop.LOOP && elapsed - anim.startDelay >= anim.length;
    }

    /**
     * Fills {@code out} (one entry per bone, by bone index) with the bones' poses at {@code elapsed} seconds. Bones the
     * animation does not touch, and every bone while it is not playing, get the rest pose.
     */
    public static void sample(BbModel model, Animation anim, double elapsed, Pose[] out) {
        for (Pose p : out) p.reset();
        if (anim == null) return;
        double t = localTime(anim, elapsed);
        if (t < 0) return;
        double w = anim.blendWeight;
        for (Map.Entry<Bone, Channels> e : anim.channels.entrySet()) {
            Pose pose = out[e.getKey().index];
            Channels ch = e.getValue();
            double[] v = value(ch.position, t);
            if (v != null) for (int i = 0; i < 3; i++) pose.position[i] = v[i] * model.positionSign[i] * w;
            v = value(ch.rotation, t);
            if (v != null) for (int i = 0; i < 3; i++) pose.rotation[i] = v[i] * model.rotationSign[i] * w;
            v = value(ch.scale, t);
            if (v != null) for (int i = 0; i < 3; i++) pose.scale[i] = 1 + (v[i] - 1) * w;
        }
    }

    /** The channel's value at {@code t} seconds, or null when it has no keyframes. */
    public static double[] value(List<Keyframe> k, double t) {
        if (k.isEmpty()) return null;
        Keyframe first = k.get(0), last = k.get(k.size() - 1);
        if (t <= first.time) return first.in.clone();
        if (t >= last.time) return last.out.clone();
        int i = 0;
        while (i + 2 < k.size() && k.get(i + 1).time <= t) i++;
        Keyframe a = k.get(i), b = k.get(i + 1);
        double span = b.time - a.time;
        double alpha = span <= 1e-9 ? 1 : (t - a.time) / span;
        double[] v = new double[3];
        if (a.interpolation == Interpolation.STEP) return a.out.clone();
        boolean bezier = a.interpolation == Interpolation.BEZIER || b.interpolation == Interpolation.BEZIER;
        boolean catmull = a.interpolation == Interpolation.CATMULLROM || b.interpolation == Interpolation.CATMULLROM;
        for (int j = 0; j < 3; j++) {
            if (bezier) v[j] = bezier(a, b, j, t);
            else if (catmull) {
                double p0 = (i > 0 ? k.get(i - 1) : a).out[j], p3 = (i + 2 < k.size() ? k.get(i + 2) : b).in[j];
                v[j] = catmullRom(p0, a.out[j], b.in[j], p3, alpha);
            } else v[j] = a.out[j] + (b.in[j] - a.out[j]) * alpha;
        }
        return v;
    }

    static double catmullRom(double p0, double p1, double p2, double p3, double t) {
        double t2 = t * t, t3 = t2 * t;
        return 0.5 * ((2 * p1) + (-p0 + p2) * t + (2 * p0 - 5 * p1 + 4 * p2 - p3) * t2 + (-p0 + 3 * p1 - 3 * p2 + p3) * t3);
    }

    /** Cubic bezier through (a.time, a.out) and (b.time, b.in) with the keyframes' handles, solved for time. */
    static double bezier(Keyframe a, Keyframe b, int axis, double t) {
        double x0 = a.time, x3 = b.time;
        double x1 = Math.max(x0, Math.min(x3, x0 + a.rightTime[axis])), x2 = Math.max(x0, Math.min(x3, x3 + b.leftTime[axis]));
        double y0 = a.out[axis], y1 = y0 + a.rightValue[axis], y3 = b.in[axis], y2 = y3 + b.leftValue[axis];
        double lo = 0, hi = 1;
        for (int n = 0; n < 40; n++) {
            double s = (lo + hi) / 2;
            if (cubic(x0, x1, x2, x3, s) < t) lo = s; else hi = s;
        }
        return cubic(y0, y1, y2, y3, (lo + hi) / 2);
    }

    private static double cubic(double p0, double p1, double p2, double p3, double s) {
        double u = 1 - s;
        return u * u * u * p0 + 3 * u * u * s * p1 + 3 * u * s * s * p2 + s * s * s * p3;
    }
}
