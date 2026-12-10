package fi.alavesa.scp049.bbmodel;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * A parsed Blockbench project. Plain data, no Bukkit: parsing, pack generation and the unit tests run anywhere.
 * <p>
 * Units: coordinates are Blockbench pixels (16 px = 1 block), angles are degrees, times are seconds.
 */
public final class BbModel {

    /** One texture. {@code png} is the embedded image. */
    public static final class Texture {
        public int index;
        public String key = "";
        public byte[] png;
        /** The UV space of the project (uv_width / uv_height): face UVs are in these units, whatever the PNG's real size. */
        public double uvWidth = 16, uvHeight = 16;
        public int imageWidth, imageHeight;
        public boolean emissive;
        /** Animated texture: a vertical strip of {@code frames} square frames, {@code frameTime} ticks each. */
        public int frames = 1, frameTime = 1;
        public boolean interpolate;

        public boolean animated() { return frames > 1; }
    }

    /** One cube face. {@code uv} = {u0, v0, u1, v1} in project UV units; {@code texture} indexes {@link BbModel#textures}. */
    public record Face(double[] uv, int texture, int rotation) { }

    public static final String[] DIRECTIONS = {"north", "east", "south", "west", "up", "down"};

    public static final class Cube {
        public String name = "";
        public String uuid = "";
        public double[] from = {0, 0, 0}, to = {0, 0, 0}, origin = {0, 0, 0}, rotation = {0, 0, 0};
        public double inflate;
        public final Map<String, Face> faces = new LinkedHashMap<>();
    }

    /** A locator or null object: a named point, attached to its parent bone. */
    public static final class Locator {
        public String name = "";
        public double[] position = {0, 0, 0};
        public Bone bone;
    }

    public static final class Bone {
        public String name = "", key = "", uuid = "";
        public double[] pivot = {0, 0, 0}, rest = {0, 0, 0};
        public Bone parent;
        public final List<Bone> children = new ArrayList<>();
        public final List<Cube> cubes = new ArrayList<>();
        /** Middle of this bone's cubes: the bone's item model is stored around it. */
        public double[] centre = {0, 0, 0};
        /** Bones wider than the item model range (48 px) are stored smaller and scaled back up by the display. */
        public double fit = 1;
        public int index;

        public boolean hasGeometry() { return !cubes.isEmpty(); }
    }

    /** How a keyframe value changes towards the next keyframe. */
    public enum Interpolation { LINEAR, CATMULLROM, BEZIER, STEP }

    /**
     * One keyframe. {@code in} is the value arriving at {@code time}, {@code out} the value leaving it (they differ
     * only for keyframes with two data points). The bezier handles are relative to the keyframe.
     */
    public static final class Keyframe {
        public double time;
        public double[] in = {0, 0, 0}, out = {0, 0, 0};
        public Interpolation interpolation = Interpolation.LINEAR;
        public double[] leftTime = {-0.1, -0.1, -0.1}, leftValue = {0, 0, 0};
        public double[] rightTime = {0.1, 0.1, 0.1}, rightValue = {0, 0, 0};
    }

    /** The keyframes of one bone in one animation, per channel, sorted by time. */
    public static final class Channels {
        public final List<Keyframe> position = new ArrayList<>(), rotation = new ArrayList<>(), scale = new ArrayList<>();

        public boolean isEmpty() { return position.isEmpty() && rotation.isEmpty() && scale.isEmpty(); }
    }

    public enum Loop { ONCE, LOOP, HOLD }

    public static final class Animation {
        public String name = "";
        public double length = 1;
        public Loop loop = Loop.ONCE;
        public double startDelay, loopDelay;
        /** 0..1: scales how far the animation moves a bone away from its rest pose. */
        public double blendWeight = 1;
        /** Blockbench's "override": the animation replaces other animations instead of adding to them. A crossfade always replaces. */
        public boolean override;
        public final Map<Bone, Channels> channels = new LinkedHashMap<>();
    }

    public String id = "", fileName = "";
    public int formatMajor = 4;
    public String modelFormat = "";
    public double resolutionWidth = 16, resolutionHeight = 16;
    public final List<Texture> textures = new ArrayList<>();
    /** Parents come before their children. */
    public final List<Bone> bones = new ArrayList<>();
    public final List<Bone> roots = new ArrayList<>();
    public final Map<String, Bone> byKey = new LinkedHashMap<>();
    public final Map<String, Locator> locators = new LinkedHashMap<>();
    public final Map<String, Animation> animations = new LinkedHashMap<>();
    /** Problems the user should hear about (skipped meshes, missing textures...). */
    public final List<String> warnings = new ArrayList<>();
    /** Details for debug logging (ignored keyframes...). */
    public final List<String> notes = new ArrayList<>();
    public double[] boundsMin = {0, 0, 0}, boundsMax = {0, 0, 0};
    /** Sign conventions of animation keyframes against the rest pose (see {@link BbModelParser}). */
    public double[] rotationSign = {1, 1, 1}, positionSign = {1, 1, 1};

    public Bone bone(String key) { return key == null ? null : byKey.get(key.toLowerCase(Locale.ROOT)); }

    public Animation animation(String name) { return name == null ? null : animations.get(name.toLowerCase(Locale.ROOT)); }

    public Locator locator(String name) { return name == null ? null : locators.get(name.toLowerCase(Locale.ROOT)); }

    /** Height in blocks of the highest cube. */
    public double heightBlocks() { return boundsMax[1] / 16.0; }
}
