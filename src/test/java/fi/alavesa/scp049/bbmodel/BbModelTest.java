package fi.alavesa.scp049.bbmodel;

import fi.alavesa.scp049.bbmodel.BbModel.Animation;
import fi.alavesa.scp049.bbmodel.BbModel.Bone;
import fi.alavesa.scp049.bbmodel.BbModel.Interpolation;
import fi.alavesa.scp049.bbmodel.BbModel.Keyframe;
import org.joml.Matrix4d;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BbModelTest {

    private static BbModel parse(String version) throws ModelException {
        return BbModelParser.parse("test", "test.bbmodel", TestModels.model(version), "auto");
    }

    @Test
    void readsHierarchyCubesLocatorsAndSkipsWhatItCannotRender() throws Exception {
        BbModel m = parse("5.0");
        assertEquals(3, m.bones.size());
        Bone root = m.bone("root"), arm = m.bone("arm"), hand = m.bone("hand");
        assertEquals(root, arm.parent);
        assertEquals(arm, hand.parent);
        assertEquals(1, root.cubes.size());
        assertEquals(1, hand.cubes.size());                       // c_hidden is invisible and not placed
        assertEquals(1, m.roots.size());
        assertEquals("hand", m.locator("eye").bone.name);
        assertTrue(m.warnings.stream().anyMatch(w -> w.contains("mesh")), "a mesh is reported");
        // the arm's cube is rotated 45 degrees about y: its bounds are wider than 2 px
        assertTrue(arm.centre[1] == 9.0);
    }

    @Test
    void boxUvFollowsTheSkinLayout() {
        BbModel.Cube c = new BbModel.Cube();
        c.from = new double[] {0, 0, 0};
        c.to = new double[] {4, 6, 2};                            // sx 4, sy 6, sz 2
        assertArrayEq(new double[] {2, 2, 6, 8}, BbModelParser.boxUv(c, "north", new double[] {0, 0}, false));
        assertArrayEq(new double[] {0, 2, 2, 8}, BbModelParser.boxUv(c, "east", new double[] {0, 0}, false));
        assertArrayEq(new double[] {6, 2, 8, 8}, BbModelParser.boxUv(c, "west", new double[] {0, 0}, false));
        assertArrayEq(new double[] {2, 0, 6, 2}, BbModelParser.boxUv(c, "up", new double[] {0, 0}, false));
        assertArrayEq(new double[] {6, 2, 10, 0}, BbModelParser.boxUv(c, "down", new double[] {0, 0}, false));
        // mirror: east shows west's rectangle, each flipped horizontally
        assertArrayEq(new double[] {8, 2, 6, 8}, BbModelParser.boxUv(c, "east", new double[] {0, 0}, true));
    }

    @Test
    void rotationOfANestedBoneMovesItsChildAboutThePivot() throws Exception {
        BbModel m = parse("5.0");
        Animation spin = m.animation("SPIN");                    // matched case-insensitively
        Pose[] poses = Pose.rest(m);
        Sampler.sample(m, spin, 0.5, poses);
        Bone arm = m.bone("arm"), hand = m.bone("hand");
        assertEquals(45, poses[arm.index].rotation[2], 1e-9);

        Sampler.sample(m, spin, 1.0 - 1e-9, poses);              // arm at ~90 degrees about z, root at ~+1 block along x
        Matrix4d[] chains = Skeleton.chains(m, poses);
        // the hand's pivot is 8 px (0.5 blocks) above the arm's pivot (0, 0.5, 0): rotating +90 about z puts it at x = -0.5
        Vector3d handPivot = chains[hand.index].transformPosition(new Vector3d(0, 1.0, 0));
        assertEquals(-0.5 + 1.0, handPivot.x, 1e-3);              // + the root's 16 px along x
        assertEquals(0.5, handPivot.y, 1e-3);
        // locator eye at (0, 17 px, 0) rides the hand
        Vector3d eye = Skeleton.locator(m.locator("eye"), chains);
        assertEquals(-0.5625 + 1.0, eye.x, 1e-3);
        assertEquals(0.5, eye.y, 1e-3);
    }

    @Test
    void blockbench4MirrorsAnimationSignsAgainstTheRestPose() throws Exception {
        BbModel v4 = parse("4.10"), v5 = parse("5.0");
        Pose[] a = Pose.rest(v4), b = Pose.rest(v5);
        Sampler.sample(v4, v4.animation("spin"), 0.5, a);
        Sampler.sample(v5, v5.animation("spin"), 0.5, b);
        assertEquals(b[v5.bone("arm").index].rotation[2], a[v4.bone("arm").index].rotation[2], 1e-9);   // z is not mirrored
        assertEquals(-b[v5.bone("root").index].position[0], a[v4.bone("root").index].position[0], 1e-9); // x position is
    }

    @Test
    void keyframesAcceptArithmeticAndIgnoreMolang() throws Exception {
        BbModel m = parse("5.0");
        // the 0.5 s keyframe "query.anim_time" is ignored (noted), the 1 s one is "8*2" = 16 px
        assertTrue(m.notes.stream().anyMatch(n -> n.contains("query.anim_time")));
        Animation spin = m.animation("spin");
        List<Keyframe> position = spin.channels.get(m.bone("root")).position;
        assertEquals(2, position.size());
        assertEquals(16, position.get(1).in[0], 1e-9);
        assertEquals(0, position.get(1).in[2], 1e-9);
        assertEquals(8, Sampler.value(position, 0.5)[0], 1e-9);   // linear between 0 and 16
    }

    @Test
    void loopModesAndDelays() {
        Animation a = new Animation();
        a.length = 2;
        a.loop = BbModel.Loop.LOOP;
        a.loopDelay = 1;
        a.startDelay = 0.5;
        assertEquals(-1, Sampler.localTime(a, 0.25), 0);          // before the start delay
        assertEquals(1.0, Sampler.localTime(a, 1.5), 1e-9);
        assertEquals(-1, Sampler.localTime(a, 3.0), 0);           // in the pause between two loops
        assertEquals(0.5, Sampler.localTime(a, 4.0), 1e-9);       // second loop
        a.loop = BbModel.Loop.HOLD;
        assertEquals(2, Sampler.localTime(a, 50), 1e-9);
        assertTrue(Sampler.finished(a, 50));
    }

    private static List<Keyframe> frames(Interpolation... modes) {
        List<Keyframe> out = new ArrayList<>();
        double[] values = {0, 10, 10, 40};
        for (int i = 0; i < modes.length; i++) {
            Keyframe k = new Keyframe();
            k.time = i;
            k.in = k.out = new double[] {values[i], 0, 0};
            k.interpolation = modes[i];
            out.add(k);
        }
        return out;
    }

    @Test
    void interpolation() {
        List<Keyframe> linear = frames(Interpolation.LINEAR, Interpolation.LINEAR);
        assertEquals(5, Sampler.value(linear, 0.5)[0], 1e-9);
        assertEquals(0, Sampler.value(linear, -3)[0], 1e-9);     // before the first keyframe
        assertEquals(10, Sampler.value(linear, 9)[0], 1e-9);     // after the last

        List<Keyframe> step = frames(Interpolation.STEP, Interpolation.LINEAR);
        assertEquals(0, Sampler.value(step, 0.99)[0], 1e-9);

        List<Keyframe> catmull = frames(Interpolation.CATMULLROM, Interpolation.CATMULLROM, Interpolation.CATMULLROM, Interpolation.CATMULLROM);
        assertEquals(10, Sampler.value(catmull, 1)[0], 1e-9);    // passes through its keyframes
        // p0=0 p1=10 p2=10 p3=40 at t=0.5, worked out by hand: 0.5 * (20 + 5 - 12.5 + 5) = 8.75
        assertEquals(8.75, Sampler.value(catmull, 1.5)[0], 1e-9);

        // bezier with the default flat handles is an ease between the two values, monotone, hits both ends
        List<Keyframe> bezier = frames(Interpolation.BEZIER, Interpolation.BEZIER);
        double prev = -1;
        for (double t = 0; t <= 1.0001; t += 0.1) {
            double v = Sampler.value(bezier, Math.min(1, t))[0];
            assertTrue(v >= prev - 1e-9, "monotone");
            prev = v;
        }
        assertEquals(10, Sampler.value(bezier, 1)[0], 1e-9);
        assertEquals(5, Sampler.value(bezier, 0.5)[0], 1e-6);
    }

    @Test
    void expressions() {
        assertEquals(7, Expr.eval("1+2*3"), 1e-12);
        assertEquals(-1.5, Expr.eval("-(1+0.5)"), 1e-12);
        assertEquals(2.5, Expr.eval(" 10 / 4 "), 1e-12);
        assertEquals(1, Expr.eval("7 % 3"), 1e-12);
        assertThrows(NumberFormatException.class, () -> Expr.eval("math.sin(1)"));
        assertThrows(NumberFormatException.class, () -> Expr.eval("query.anim_time"));
        assertThrows(NumberFormatException.class, () -> Expr.eval("1+"));
        assertThrows(NumberFormatException.class, () -> Expr.eval("(1"));
    }

    @Test
    void notAProject() {
        assertThrows(ModelException.class, () -> BbModelParser.parse("x", "x.bbmodel", "[]", "auto"));
        assertThrows(ModelException.class, () -> BbModelParser.parse("x", "x.bbmodel", "{\"elements\":[]}", "auto"));
        assertNull(null);
        assertNotNull(TestModels.png());
    }

    private static void assertArrayEq(double[] expected, double[] actual) {
        assertEquals(expected.length, actual.length);
        for (int i = 0; i < expected.length; i++) assertEquals(expected[i], actual[i], 1e-9, "index " + i);
    }
}
