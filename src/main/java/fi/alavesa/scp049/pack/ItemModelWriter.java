package fi.alavesa.scp049.pack;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import fi.alavesa.scp049.bbmodel.BbModel;
import fi.alavesa.scp049.bbmodel.BbModel.Bone;
import fi.alavesa.scp049.bbmodel.BbModel.Cube;
import fi.alavesa.scp049.bbmodel.BbModel.Face;
import fi.alavesa.scp049.bbmodel.BbModel.Texture;
import fi.alavesa.scp049.config.Settings;

import java.util.Map;

/**
 * Writes one bone of a {@link BbModel} as a vanilla item model (26.3 syntax: elements take free Euler rotations).
 * <p>
 * Every coordinate is made relative to the bone's {@code centre} (then +8, the middle of the 16 px item model
 * space) and multiplied by the bone's {@code fit}, so cubes far from the model origin and bones wider than the
 * item model range still fit. The display's transformation moves and scales the result back, and applies the bone's
 * rotation and the animation: the JSON never contains any of it.
 */
public final class ItemModelWriter {

    private ItemModelWriter() { }

    /** Resource location of a bone's item model / definition: {@code scp049:<role>/<bone>[_e]}. */
    public static String itemId(BbModel model, Bone bone, boolean emissive) {
        return Settings.NAMESPACE + ":" + model.id + "/" + bone.key + (emissive ? "_e" : "");
    }

    /** True when the bone has at least one face that uses an emissive (or a non-emissive) texture. */
    public static boolean hasFaces(BbModel model, Bone bone, boolean emissive) {
        for (Cube cube : bone.cubes) {
            for (Face f : cube.faces.values()) if (model.textures.get(f.texture()).emissive == emissive) return true;
        }
        return false;
    }

    /** @param emissive true: only the faces with an emissive texture; false: all the others */
    public static JsonObject model(BbModel model, Bone bone, boolean emissive) {
        JsonObject out = new JsonObject();
        JsonObject textures = new JsonObject();
        for (Texture t : model.textures) {
            String location = Settings.NAMESPACE + ":item/" + model.id + "/" + t.key;
            if (t.index == 0) textures.addProperty("particle", location);
            textures.addProperty(String.valueOf(t.index), location);
        }
        out.add("textures", textures);
        JsonArray elements = new JsonArray();
        for (Cube cube : bone.cubes) {
            JsonObject element = element(model, cube, bone, emissive);
            if (element != null) elements.add(element);
        }
        out.add("elements", elements);
        return out;
    }

    private static JsonObject element(BbModel model, Cube cube, Bone bone, boolean emissive) {
        JsonObject faces = new JsonObject();
        for (Map.Entry<String, Face> entry : cube.faces.entrySet()) {
            Face face = entry.getValue();
            Texture tex = model.textures.get(face.texture());
            if (tex.emissive != emissive) continue;
            JsonObject f = new JsonObject();
            JsonArray uv = new JsonArray();
            uv.add(round(face.uv()[0] * 16 / tex.uvWidth));
            uv.add(round(face.uv()[1] * 16 / tex.uvHeight));
            uv.add(round(face.uv()[2] * 16 / tex.uvWidth));
            uv.add(round(face.uv()[3] * 16 / tex.uvHeight));
            f.add("uv", uv);
            f.addProperty("texture", "#" + face.texture());
            if (face.rotation() != 0) f.addProperty("rotation", face.rotation());
            faces.add(entry.getKey(), f);
        }
        if (faces.isEmpty()) return null;
        double[] from = new double[3], to = new double[3], pivot = new double[3];
        for (int i = 0; i < 3; i++) {
            double lo = Math.min(cube.from[i], cube.to[i]) - cube.inflate, hi = Math.max(cube.from[i], cube.to[i]) + cube.inflate;
            from[i] = (lo - bone.centre[i]) * bone.fit + 8;
            to[i] = (hi - bone.centre[i]) * bone.fit + 8;
            pivot[i] = (cube.origin[i] - bone.centre[i]) * bone.fit + 8;
        }
        JsonObject json = new JsonObject();
        json.add("from", array(from));
        json.add("to", array(to));
        double[] r = cube.rotation;
        if (Math.abs(r[0]) + Math.abs(r[1]) + Math.abs(r[2]) > 1e-6) {
            JsonObject rotation = new JsonObject();
            rotation.add("origin", array(pivot));
            rotation.addProperty("x", round(r[0]));
            rotation.addProperty("y", round(r[1]));
            rotation.addProperty("z", round(r[2]));
            json.add("rotation", rotation);
        }
        json.add("faces", faces);
        return json;
    }

    /** The item model definition (items/<role>/<bone>.json) that points at the model. */
    public static JsonObject definition(BbModel model, Bone bone, boolean emissive) {
        JsonObject ref = new JsonObject();
        ref.addProperty("type", "minecraft:model");
        ref.addProperty("model", Settings.NAMESPACE + ":item/" + model.id + "/" + bone.key + (emissive ? "_e" : ""));
        JsonObject def = new JsonObject();
        def.add("model", ref);
        return def;
    }

    /** The texture's animation.mcmeta, or null for a still texture. */
    public static JsonObject mcmeta(Texture t) {
        if (!t.animated()) return null;
        JsonObject animation = new JsonObject();
        animation.addProperty("frametime", t.frameTime);
        animation.addProperty("interpolate", t.interpolate);
        JsonObject root = new JsonObject();
        root.add("animation", animation);
        return root;
    }

    private static JsonArray array(double[] v) {
        JsonArray a = new JsonArray();
        for (double d : v) a.add(round(d));
        return a;
    }

    private static double round(double v) { return Math.round(v * 10_000.0) / 10_000.0; }
}
