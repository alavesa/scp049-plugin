package fi.alavesa.scp049.bbmodel;

/** One bone's animated offsets: position in pixels, rotation in degrees (added to the rest rotation), scale. */
public final class Pose {

    public final double[] position = {0, 0, 0}, rotation = {0, 0, 0}, scale = {1, 1, 1};

    public void reset() {
        for (int i = 0; i < 3; i++) { position[i] = 0; rotation[i] = 0; scale[i] = 1; }
    }

    /** this = this * (1 - t) + other * t. */
    public void lerp(Pose other, double t) {
        for (int i = 0; i < 3; i++) {
            position[i] += (other.position[i] - position[i]) * t;
            rotation[i] += (other.rotation[i] - rotation[i]) * t;
            scale[i] += (other.scale[i] - scale[i]) * t;
        }
    }

    public static Pose[] rest(BbModel model) {
        Pose[] poses = new Pose[model.bones.size()];
        for (int i = 0; i < poses.length; i++) poses[i] = new Pose();
        return poses;
    }
}
