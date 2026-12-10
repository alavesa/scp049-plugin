package fi.alavesa.scp049.bbmodel;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import fi.alavesa.scp049.bbmodel.BbModel.Animation;
import fi.alavesa.scp049.bbmodel.BbModel.Bone;
import fi.alavesa.scp049.bbmodel.BbModel.Channels;
import fi.alavesa.scp049.bbmodel.BbModel.Cube;
import fi.alavesa.scp049.bbmodel.BbModel.Face;
import fi.alavesa.scp049.bbmodel.BbModel.Interpolation;
import fi.alavesa.scp049.bbmodel.BbModel.Keyframe;
import fi.alavesa.scp049.bbmodel.BbModel.Locator;
import fi.alavesa.scp049.bbmodel.BbModel.Loop;
import fi.alavesa.scp049.bbmodel.BbModel.Texture;
import fi.alavesa.scp049.util.Png;
import org.joml.Matrix4d;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Reads a Blockbench project ({@code .bbmodel}, JSON) into a {@link BbModel}.
 * <p>
 * Conventions replicated from Blockbench: 16 px per block; group and cube rotations are Euler angles applied in
 * Z, Y, X order about the element's origin; a bone moves/rotates/scales about its own pivot; animation rotation is
 * added to the bone's rest rotation. Blockbench 4.x writes animation X/Y rotation and X position mirrored against
 * the rest pose, 5.x does not (see {@link #signs}); the sign mode decides which.
 */
public final class BbModelParser {

    private BbModelParser() { }

    /**
     * @param signMode "auto" (by the file's format version), "4" or "5"
     * @throws ModelException when the file is not a Blockbench project
     */
    public static BbModel parse(String id, String fileName, String json, String signMode) throws ModelException {
        JsonObject root;
        try {
            JsonElement parsed = JsonParser.parseString(json);
            if (!parsed.isJsonObject()) throw new ModelException(fileName + ": the file is not a JSON object");
            root = parsed.getAsJsonObject();
        } catch (RuntimeException e) {
            throw new ModelException(fileName + ": the file is not valid JSON (" + e.getMessage() + ")");
        }
        if (!isArray(root, "elements") || !isArray(root, "outliner"))
            throw new ModelException(fileName + ": no 'elements' / 'outliner' array - is this a Blockbench project (.bbmodel)?");

        BbModel model = new BbModel();
        model.id = id;
        model.fileName = fileName;
        JsonObject meta = isObject(root, "meta") ? root.getAsJsonObject("meta") : new JsonObject();
        model.modelFormat = str(meta.get("model_format"), "");
        try {
            model.formatMajor = Integer.parseInt(str(meta.get("format_version"), "4.0").split("\\.")[0]);
        } catch (NumberFormatException e) {
            throw new ModelException(fileName + ": meta.format_version is not a version number");
        }
        if (isObject(root, "resolution")) {
            JsonObject r = root.getAsJsonObject("resolution");
            model.resolutionWidth = positive(num(r.get("width"), 16), 16);
            model.resolutionHeight = positive(num(r.get("height"), 16), 16);
        }
        signs(model, signMode);

        Map<String, Integer> textureIds = readTextures(root, model);
        Map<String, Cube> cubes = new HashMap<>();
        Map<String, JsonObject> locatorJson = new HashMap<>();
        readElements(root, model, textureIds, cubes, locatorJson);

        // groups (Blockbench 5 keeps their definitions apart from the outliner tree)
        Map<String, JsonObject> groups = new HashMap<>();
        if (isArray(root, "groups")) {
            for (JsonElement g : root.getAsJsonArray("groups")) {
                if (g.isJsonObject() && g.getAsJsonObject().has("uuid")) groups.put(g.getAsJsonObject().get("uuid").getAsString(), g.getAsJsonObject());
            }
        }
        Set<String> placed = new HashSet<>();
        for (JsonElement node : root.getAsJsonArray("outliner")) {
            if (node.isJsonObject()) readGroup(node.getAsJsonObject(), null, model, groups, cubes, locatorJson, placed);
        }
        // cubes and locators that hang directly under the project root, or that no group lists
        Bone implicit = null;
        for (Map.Entry<String, Cube> e : cubes.entrySet()) {
            if (placed.contains(e.getKey())) continue;
            if (implicit == null) implicit = newBone(model, "root", "", null, new double[3], new double[3]);
            implicit.cubes.add(e.getValue());
        }
        for (Map.Entry<String, JsonObject> e : locatorJson.entrySet()) {
            if (placed.contains(e.getKey())) continue;
            if (implicit == null) implicit = newBone(model, "root", "", null, new double[3], new double[3]);
            addLocator(model, implicit, e.getValue());
        }

        double[] min = {Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE}, max = {-Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE};
        for (Bone bone : model.bones) {
            if (bone.cubes.isEmpty()) continue;
            double[] lo = {Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE}, hi = {-Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE};
            for (Cube cube : bone.cubes) extend(cube, lo, hi);
            double worst = 0;
            for (int i = 0; i < 3; i++) {
                bone.centre[i] = (lo[i] + hi[i]) / 2;
                worst = Math.max(worst, (hi[i] - lo[i]) / 2);
                min[i] = Math.min(min[i], lo[i]);
                max[i] = Math.max(max[i], hi[i]);
            }
            // a model element may span -16..32 px: 24 px either side of the centre
            bone.fit = worst > 24 ? 24 / worst : 1;
            if (bone.fit != 1) model.warnings.add("bone '" + bone.name + "' is wider than 48 px; it is stored at " + Math.round(bone.fit * 100)
                + "% and scaled back up by its display (split it into two bones for full texture sharpness)");
        }
        if (min[0] == Double.MAX_VALUE) throw new ModelException(fileName + ": the model has no cubes");
        model.boundsMin = min;
        model.boundsMax = max;

        if (isArray(root, "animations")) readAnimations(root.getAsJsonArray("animations"), model);
        return model;
    }

    private static void signs(BbModel model, String mode) {
        boolean v4 = switch (mode) {
            case "4" -> true;
            case "5" -> false;
            default -> model.formatMajor < 5;
        };
        model.rotationSign = v4 ? new double[] {-1, -1, 1} : new double[] {1, 1, 1};
        model.positionSign = v4 ? new double[] {-1, 1, 1} : new double[] {1, 1, 1};
    }

    // ------------------------------------------------------------------ textures

    private static Map<String, Integer> readTextures(JsonObject root, BbModel model) throws ModelException {
        Map<String, Integer> ids = new HashMap<>();
        if (!isArray(root, "textures")) return ids;
        Set<String> used = new HashSet<>();
        for (JsonElement el : root.getAsJsonArray("textures")) {
            JsonObject t = el.isJsonObject() ? el.getAsJsonObject() : new JsonObject();
            Texture tex = new Texture();
            tex.index = model.textures.size();
            String key = sanitize(str(t.get("name"), "texture" + tex.index).replaceAll("(?i)\\.png$", ""));
            if (key.isEmpty()) key = "texture" + tex.index;
            if (!used.add(key)) { key = key + "_" + tex.index; used.add(key); }
            tex.key = key;
            String source = str(t.get("source"), "");
            int comma = source.indexOf("base64,");
            if (!source.startsWith("data:") || comma < 0)
                throw new ModelException(model.fileName + ": texture '" + key + "' has no embedded image - save the project with the texture embedded (Texture > 'Embed texture')");
            try {
                tex.png = Base64.getDecoder().decode(source.substring(comma + 7).trim());
            } catch (IllegalArgumentException e) {
                throw new ModelException(model.fileName + ": texture '" + key + "' is not valid base64");
            }
            int[] size = Png.size(tex.png);
            if (size == null) throw new ModelException(model.fileName + ": texture '" + key + "' is not a PNG image");
            tex.imageWidth = size[0];
            tex.imageHeight = size[1];
            tex.uvWidth = positive(num(t.get("uv_width"), model.resolutionWidth), model.resolutionWidth);
            tex.uvHeight = positive(num(t.get("uv_height"), model.resolutionHeight), model.resolutionHeight);
            tex.emissive = "emissive".equals(str(t.get("render_mode"), "default"));
            if (t.has("frame_time") && size[1] > size[0] && size[1] % size[0] == 0) {
                tex.frames = size[1] / size[0];
                tex.frameTime = Math.max(1, (int) Math.round(num(t.get("frame_time"), 1)));
                tex.interpolate = bool(t.get("frame_interpolate"), false);
                if (!"loop".equals(str(t.get("frame_order_type"), "loop")))
                    model.warnings.add("texture '" + key + "': frame_order_type '" + str(t.get("frame_order_type"), "") + "' is not supported, frames play in order");
            }
            model.textures.add(tex);
            ids.put(String.valueOf(tex.index), tex.index);
            for (String field : new String[] {"id", "uuid"}) {
                String v = str(t.get(field), "");
                if (!v.isEmpty()) ids.put(v, tex.index);
            }
        }
        return ids;
    }

    // ------------------------------------------------------------------ elements

    private static void readElements(JsonObject root, BbModel model, Map<String, Integer> textureIds, Map<String, Cube> cubes,
                                     Map<String, JsonObject> locators) throws ModelException {
        int n = 0;
        for (JsonElement el : root.getAsJsonArray("elements")) {
            n++;
            if (!el.isJsonObject()) continue;
            JsonObject e = el.getAsJsonObject();
            String type = str(e.get("type"), "cube");
            String name = str(e.get("name"), type + " #" + n);
            String uuid = str(e.get("uuid"), "element" + n);
            switch (type) {
                case "cube" -> {
                    if (!bool(e.get("export"), true) || !bool(e.get("visibility"), true)) continue;
                    cubes.put(uuid, readCube(e, name, uuid, model, textureIds));
                }
                case "locator", "null_object" -> locators.put(uuid, e);
                case "mesh" -> model.warnings.add("mesh '" + name + "' is skipped: item models cannot render arbitrary meshes (use cubes)");
                default -> model.warnings.add("element '" + name + "' has the unsupported type '" + type + "' and is skipped");
            }
        }
    }

    private static Cube readCube(JsonObject e, String name, String uuid, BbModel model, Map<String, Integer> textureIds) throws ModelException {
        Cube cube = new Cube();
        cube.name = name;
        cube.uuid = uuid;
        cube.from = vec3(e.get("from"), cube.from);
        cube.to = vec3(e.get("to"), cube.to);
        cube.origin = vec3(e.get("origin"), cube.from);
        cube.rotation = vec3(e.get("rotation"), cube.rotation);
        cube.inflate = num(e.get("inflate"), 0);
        boolean boxUv = bool(e.get("box_uv"), false);
        double[] offset = e.has("uv_offset") ? vec2(e.get("uv_offset")) : new double[2];
        boolean mirror = bool(e.get("mirror_uv"), false);
        JsonObject faces = isObject(e, "faces") ? e.getAsJsonObject("faces") : new JsonObject();
        for (String dir : BbModel.DIRECTIONS) {
            JsonObject f = faces.has(dir) && faces.get(dir).isJsonObject() ? faces.getAsJsonObject(dir) : null;
            JsonElement textureRef = f == null ? null : f.get("texture");
            if (f == null || textureRef == null || textureRef.isJsonNull()) continue;       // no texture = no face
            Integer texture = textureIds.get(textureRef.getAsString().replaceAll("\\.0+$", ""));
            if (texture == null) throw new ModelException(model.fileName + ": cube '" + name + "' face " + dir + " uses texture '" + textureRef.getAsString() + "' which the project does not have");
            double[] uv;
            if (f.has("uv") && f.get("uv").isJsonArray() && f.getAsJsonArray("uv").size() == 4) {
                JsonArray a = f.getAsJsonArray("uv");
                uv = new double[] {a.get(0).getAsDouble(), a.get(1).getAsDouble(), a.get(2).getAsDouble(), a.get(3).getAsDouble()};
            } else if (boxUv) {
                uv = boxUv(cube, dir, offset, mirror);
            } else {
                throw new ModelException(model.fileName + ": cube '" + name + "' face " + dir + " has a texture but no uv");
            }
            cube.faces.put(dir, new Face(uv, texture, (int) num(f.get("rotation"), 0)));
        }
        return cube;
    }

    /**
     * The UV rectangle of a face in Blockbench's "box UV" layout (the Minecraft skin layout): the six faces are
     * laid out around the offset from the cube's rounded-down size; mirror swaps east and west and flips each face.
     */
    public static double[] boxUv(Cube cube, String dir, double[] offset, boolean mirror) {
        double sx = Math.floor(Math.abs(cube.to[0] - cube.from[0])), sy = Math.floor(Math.abs(cube.to[1] - cube.from[1])), sz = Math.floor(Math.abs(cube.to[2] - cube.from[2]));
        double u = offset[0], v = offset[1];
        String d = dir;
        if (mirror && d.equals("east")) d = "west";
        else if (mirror && d.equals("west")) d = "east";
        double[] r = switch (d) {
            case "east" -> new double[] {u, v + sz, u + sz, v + sz + sy};
            case "north" -> new double[] {u + sz, v + sz, u + sz + sx, v + sz + sy};
            case "west" -> new double[] {u + sz + sx, v + sz, u + 2 * sz + sx, v + sz + sy};
            case "south" -> new double[] {u + 2 * sz + sx, v + sz, u + 2 * sz + 2 * sx, v + sz + sy};
            case "up" -> new double[] {u + sz, v, u + sz + sx, v + sz};
            default -> new double[] {u + sz + sx, v + sz, u + sz + 2 * sx, v};              // down: v runs backwards
        };
        if (mirror) return new double[] {r[2], r[1], r[0], r[3]};
        return r;
    }

    /** Grows {@code lo}/{@code hi} by the cube's corners, with the cube's own rotation about its origin applied. */
    private static void extend(Cube cube, double[] lo, double[] hi) {
        Matrix4d m = new Matrix4d();
        boolean rotated = cube.rotation[0] != 0 || cube.rotation[1] != 0 || cube.rotation[2] != 0;
        if (rotated) {
            m.translate(cube.origin[0], cube.origin[1], cube.origin[2])
                .rotateZYX(Math.toRadians(cube.rotation[2]), Math.toRadians(cube.rotation[1]), Math.toRadians(cube.rotation[0]))
                .translate(-cube.origin[0], -cube.origin[1], -cube.origin[2]);
        }
        Vector3d p = new Vector3d();
        for (int i = 0; i < 8; i++) {
            p.set((i & 1) == 0 ? Math.min(cube.from[0], cube.to[0]) - cube.inflate : Math.max(cube.from[0], cube.to[0]) + cube.inflate,
                (i & 2) == 0 ? Math.min(cube.from[1], cube.to[1]) - cube.inflate : Math.max(cube.from[1], cube.to[1]) + cube.inflate,
                (i & 4) == 0 ? Math.min(cube.from[2], cube.to[2]) - cube.inflate : Math.max(cube.from[2], cube.to[2]) + cube.inflate);
            if (rotated) m.transformPosition(p);
            lo[0] = Math.min(lo[0], p.x); hi[0] = Math.max(hi[0], p.x);
            lo[1] = Math.min(lo[1], p.y); hi[1] = Math.max(hi[1], p.y);
            lo[2] = Math.min(lo[2], p.z); hi[2] = Math.max(hi[2], p.z);
        }
    }

    // ------------------------------------------------------------------ outliner

    private static Bone newBone(BbModel model, String name, String uuid, Bone parent, double[] pivot, double[] rest) {
        Bone b = new Bone();
        b.name = name;
        b.uuid = uuid;
        b.pivot = pivot;
        b.rest = rest;
        b.parent = parent;
        String key = sanitize(name);
        if (key.isEmpty()) key = "bone";
        String unique = key;
        for (int i = 2; model.byKey.containsKey(unique); i++) unique = key + "_" + i;
        b.key = unique;
        b.index = model.bones.size();
        model.bones.add(b);
        model.byKey.put(unique, b);
        if (parent == null) model.roots.add(b); else parent.children.add(b);
        return b;
    }

    private static void readGroup(JsonObject node, Bone parent, BbModel model, Map<String, JsonObject> groups, Map<String, Cube> cubes,
                                  Map<String, JsonObject> locators, Set<String> placed) {
        String uuid = str(node.get("uuid"), "");
        JsonObject def = !node.has("name") && groups.containsKey(uuid) ? groups.get(uuid) : node;
        if (!bool(def.get("export"), true) || !bool(def.get("visibility"), true)) return;
        Bone b = newBone(model, str(def.get("name"), "group"), uuid, parent, vec3(def.get("origin"), new double[3]), vec3(def.get("rotation"), new double[3]));
        if (!node.has("children") || !node.get("children").isJsonArray()) return;
        for (JsonElement child : node.getAsJsonArray("children")) {
            if (child.isJsonPrimitive()) {
                String id = child.getAsString();
                Cube cube = cubes.get(id);
                if (cube != null) { b.cubes.add(cube); placed.add(id); }
                JsonObject loc = locators.get(id);
                if (loc != null) { addLocator(model, b, loc); placed.add(id); }
            } else if (child.isJsonObject()) {
                readGroup(child.getAsJsonObject(), b, model, groups, cubes, locators, placed);
            }
        }
    }

    private static void addLocator(BbModel model, Bone bone, JsonObject json) {
        Locator l = new Locator();
        l.name = str(json.get("name"), "locator");
        l.position = vec3(json.has("position") ? json.get("position") : json.get("from"), new double[3]);
        l.bone = bone;
        if (model.locators.putIfAbsent(l.name.toLowerCase(Locale.ROOT), l) != null)
            model.warnings.add("locator '" + l.name + "' exists more than once; the first one is used");
    }

    // ------------------------------------------------------------------ animations

    private static void readAnimations(JsonArray animations, BbModel model) {
        for (JsonElement el : animations) {
            if (!el.isJsonObject()) continue;
            JsonObject a = el.getAsJsonObject();
            Animation anim = new Animation();
            anim.name = str(a.get("name"), "animation");
            anim.length = Math.max(0.01, num(a.get("length"), 1));
            anim.loop = switch (str(a.get("loop"), "once")) {
                case "loop" -> Loop.LOOP;
                case "hold" -> Loop.HOLD;
                default -> Loop.ONCE;
            };
            anim.startDelay = Math.max(0, expr(a.get("start_delay"), 0, model, anim.name, "start_delay"));
            anim.loopDelay = Math.max(0, expr(a.get("loop_delay"), 0, model, anim.name, "loop_delay"));
            anim.blendWeight = Math.max(0, Math.min(1, expr(a.get("blend_weight"), 1, model, anim.name, "blend_weight")));
            anim.override = bool(a.get("override"), false);
            if (isObject(a, "animators")) {
                for (Map.Entry<String, JsonElement> entry : a.getAsJsonObject("animators").entrySet()) {
                    if (!entry.getValue().isJsonObject()) continue;
                    readAnimator(entry.getKey(), entry.getValue().getAsJsonObject(), anim, model);
                }
            }
            model.animations.put(anim.name.toLowerCase(Locale.ROOT), anim);
        }
    }

    private static void readAnimator(String uuid, JsonObject animator, Animation anim, BbModel model) {
        String name = str(animator.get("name"), uuid);
        String type = str(animator.get("type"), "bone");
        if (!type.equals("bone")) {
            model.notes.add("animation '" + anim.name + "': the '" + type + "' animator '" + name + "' is ignored (only bones are animated)");
            return;
        }
        Bone bone = null;
        for (Bone b : model.bones) if (!b.uuid.isEmpty() && b.uuid.equals(uuid)) { bone = b; break; }
        if (bone == null) bone = model.bone(sanitize(name));
        if (bone == null) {
            model.warnings.add("animation '" + anim.name + "': the animator '" + name + "' matches no bone and is skipped");
            return;
        }
        Channels ch = new Channels();
        if (isArray(animator, "keyframes")) {
            for (JsonElement kfEl : animator.getAsJsonArray("keyframes")) {
                if (!kfEl.isJsonObject()) continue;
                JsonObject kf = kfEl.getAsJsonObject();
                String channel = str(kf.get("channel"), "");
                List<Keyframe> target = switch (channel) {
                    case "position" -> ch.position;
                    case "rotation" -> ch.rotation;
                    case "scale" -> ch.scale;
                    default -> null;
                };
                if (target == null) {
                    model.notes.add("animation '" + anim.name + "': the '" + channel + "' keyframe of '" + name + "' is ignored (effects, sounds and particles are not played)");
                    continue;
                }
                if (!isArray(kf, "data_points") || kf.getAsJsonArray("data_points").isEmpty()) continue;
                JsonArray points = kf.getAsJsonArray("data_points");
                double fallback = channel.equals("scale") ? 1 : 0;
                try {
                    Keyframe k = new Keyframe();
                    k.time = num(kf.get("time"), 0);
                    k.in = point(points.get(0), fallback);
                    k.out = points.size() > 1 ? point(points.get(1), fallback) : k.in;
                    k.interpolation = switch (str(kf.get("interpolation"), "linear")) {
                        case "catmullrom" -> Interpolation.CATMULLROM;
                        case "bezier" -> Interpolation.BEZIER;
                        case "step" -> Interpolation.STEP;
                        default -> Interpolation.LINEAR;
                    };
                    k.leftTime = vec3(kf.get("bezier_left_time"), k.leftTime);
                    k.leftValue = vec3(kf.get("bezier_left_value"), k.leftValue);
                    k.rightTime = vec3(kf.get("bezier_right_time"), k.rightTime);
                    k.rightValue = vec3(kf.get("bezier_right_value"), k.rightValue);
                    target.add(k);
                } catch (NumberFormatException e) {
                    model.notes.add("animation '" + anim.name + "': a " + channel + " keyframe of '" + name + "' at " + num(kf.get("time"), 0) + " s is ignored (" + e.getMessage() + ")");
                }
            }
        }
        Comparator<Keyframe> byTime = Comparator.comparingDouble(k -> k.time);
        ch.position.sort(byTime);
        ch.rotation.sort(byTime);
        ch.scale.sort(byTime);
        if (!ch.isEmpty()) anim.channels.put(bone, ch);
    }

    /** x, y, z of a data point; each is a number or an arithmetic expression. */
    private static double[] point(JsonElement el, double fallback) {
        double[] v = {fallback, fallback, fallback};
        if (!el.isJsonObject()) throw new NumberFormatException("data point is not an object");
        JsonObject p = el.getAsJsonObject();
        String[] axes = {"x", "y", "z"};
        for (int i = 0; i < 3; i++) {
            JsonElement c = p.get(axes[i]);
            if (c == null || c.isJsonNull()) continue;
            if (c.isJsonPrimitive() && c.getAsJsonPrimitive().isNumber()) { v[i] = c.getAsDouble(); continue; }
            String text = c.getAsString().trim();
            v[i] = text.isEmpty() ? fallback : Expr.eval(text);
        }
        return v;
    }

    private static double expr(JsonElement e, double def, BbModel model, String anim, String field) {
        if (e == null || e.isJsonNull()) return def;
        if (e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber()) return e.getAsDouble();
        String text = e.getAsString().trim();
        if (text.isEmpty()) return def;
        try {
            return Expr.eval(text);
        } catch (NumberFormatException ex) {
            model.notes.add("animation '" + anim + "': " + field + " " + ex.getMessage() + " - using " + def);
            return def;
        }
    }

    // ------------------------------------------------------------------ json helpers

    public static String sanitize(String s) { return s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "_"); }

    static boolean isArray(JsonObject o, String k) { return o.has(k) && o.get(k).isJsonArray(); }

    static boolean isObject(JsonObject o, String k) { return o.has(k) && o.get(k).isJsonObject(); }

    static String str(JsonElement e, String d) { return e == null || !e.isJsonPrimitive() ? d : e.getAsString(); }

    static double num(JsonElement e, double d) {
        if (e == null || !e.isJsonPrimitive()) return d;
        try { return e.getAsDouble(); } catch (NumberFormatException ex) { return d; }
    }

    static boolean bool(JsonElement e, boolean d) { return e == null || !e.isJsonPrimitive() ? d : e.getAsBoolean(); }

    static double positive(double v, double d) { return v > 0 ? v : d; }

    static double[] vec3(JsonElement e, double[] d) {
        if (e == null || !e.isJsonArray() || e.getAsJsonArray().size() < 3) return d.clone();
        JsonArray a = e.getAsJsonArray();
        return new double[] {a.get(0).getAsDouble(), a.get(1).getAsDouble(), a.get(2).getAsDouble()};
    }

    static double[] vec2(JsonElement e) {
        JsonArray a = e.getAsJsonArray();
        return new double[] {a.get(0).getAsDouble(), a.get(1).getAsDouble()};
    }
}
