package fi.alavesa.scp049.bbmodel;

import fi.alavesa.scp049.bbmodel.BbModel.Bone;
import fi.alavesa.scp049.bbmodel.BbModel.Locator;
import org.joml.Matrix4d;
import org.joml.Vector3d;

/**
 * Turns poses into one matrix per bone. All spaces are in blocks (pixels / 16), in the model's own frame:
 * <pre>  local(b) = T(pivot + pos) * Rzyx(rest + rot) * S(scale) * T(-pivot)
 *   chain(b) = chain(parent) * local(b)
 *   display(b) = chain(b) * T(centre) * S(1 / fit)     (for the ItemDisplay of the bone's item model)</pre>
 * The bone's item model is stored around the middle of its cubes ({@code centre}), so T(centre) puts the model's own
 * origin back in place.
 */
public final class Skeleton {

    private static final double U = 1.0 / 16.0;

    private Skeleton() { }

    /** Chain matrices of every bone. {@code poses} has one entry per bone, by index. */
    public static Matrix4d[] chains(BbModel model, Pose[] poses) {
        Matrix4d[] out = new Matrix4d[model.bones.size()];
        for (Bone bone : model.bones) {          // parents come first
            Matrix4d local = local(bone, poses[bone.index]);
            out[bone.index] = bone.parent == null ? local : new Matrix4d(out[bone.parent.index]).mul(local);
        }
        return out;
    }

    static Matrix4d local(Bone bone, Pose pose) {
        double px = bone.pivot[0] * U, py = bone.pivot[1] * U, pz = bone.pivot[2] * U;
        Matrix4d m = new Matrix4d().translate(px + pose.position[0] * U, py + pose.position[1] * U, pz + pose.position[2] * U);
        double rx = Math.toRadians(bone.rest[0] + pose.rotation[0]), ry = Math.toRadians(bone.rest[1] + pose.rotation[1]), rz = Math.toRadians(bone.rest[2] + pose.rotation[2]);
        if (rx != 0 || ry != 0 || rz != 0) m.rotateZYX(rz, ry, rx);
        if (pose.scale[0] != 1 || pose.scale[1] != 1 || pose.scale[2] != 1) m.scale(pose.scale[0], pose.scale[1], pose.scale[2]);
        return m.translate(-px, -py, -pz);
    }

    /** The matrix for the ItemDisplay that shows the bone's item model, in model space. */
    public static Matrix4d display(Bone bone, Matrix4d chain) {
        Matrix4d m = new Matrix4d(chain).translate(bone.centre[0] * U, bone.centre[1] * U, bone.centre[2] * U);
        if (bone.fit != 1) m.scale(1 / bone.fit);
        return m;
    }

    /** Where a locator is in model space (blocks) for the given chains. */
    public static Vector3d locator(Locator locator, Matrix4d[] chains) {
        return chains[locator.bone.index].transformPosition(new Vector3d(locator.position[0] * U, locator.position[1] * U, locator.position[2] * U));
    }
}
