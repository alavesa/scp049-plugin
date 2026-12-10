package fi.alavesa.scp049.pack;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import fi.alavesa.scp049.bbmodel.BbModel;
import fi.alavesa.scp049.bbmodel.BbModel.Bone;
import fi.alavesa.scp049.bbmodel.BbModel.Texture;
import fi.alavesa.scp049.config.Settings;
import fi.alavesa.scp049.util.Hashing;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Builds the resource pack: one item model + definition per bone of every model, the textures, the custom sounds
 * (sounds.json + the user's .ogg files), the caption font and text shader, and pack.mcmeta. Output goes to
 * {@code generated/}: the unzipped {@code pack/} folder, {@code pack.zip}, {@code pack.sha1} and
 * {@code inputs.sha256} (the fingerprint of everything the pack was built from, so an unchanged input builds nothing).
 * <p>
 * No Bukkit API here: call it off the server thread.
 */
public final class PackBuilder {

    /** The sound names of /049 sound. */
    public static final List<String> SOUND_NAMES = List.of("idle", "spotted", "chase", "lost", "search", "cure");
    private static final Pattern SOUND_FILE = Pattern.compile("^(" + String.join("|", SOUND_NAMES) + ")(?:[_-]?\\d+)?\\.ogg$");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    /** What a build produced. {@code rebuilt} is false when the inputs had not changed and the existing pack was kept. */
    public record Result(byte[] zip, String sha1, boolean rebuilt, List<String> warnings, List<String> soundNames) { }

    private PackBuilder() { }

    /**
     * @param models     role -> model; the role is the model's id in the pack
     * @param staticPack the plugin's own pack files (font, shaders, voice sounds...), path -> bytes
     * @param vanillaVsh vanilla core/text vertex shader of 26.3
     * @param vanillaFsh vanilla core/text fragment shader of 26.3
     * @throws IOException when a file cannot be read or written, or a sound file is not an Ogg
     */
    public static Result build(Path dataFolder, Settings settings, String pluginVersion, Map<String, BbModel> models, Map<String, byte[]> staticPack,
                               String vanillaVsh, String vanillaFsh) throws IOException {
        Path generated = dataFolder.resolve("generated");
        Files.createDirectories(generated);
        Path soundsDir = dataFolder.resolve("sounds");
        Map<String, byte[]> soundFiles = readSounds(soundsDir);
        List<String> warnings = new ArrayList<>();

        String fingerprint = fingerprint(pluginVersion, settings, models, soundFiles, staticPack, vanillaVsh, vanillaFsh);
        Path zipPath = generated.resolve("pack.zip"), inputsPath = generated.resolve("inputs.sha256");
        if (Files.isRegularFile(zipPath) && Files.isRegularFile(inputsPath) && Files.readString(inputsPath).trim().equals(fingerprint)) {
            byte[] zip = Files.readAllBytes(zipPath);
            return new Result(zip, Hashing.sha1Hex(zip), false, warnings, soundNames(soundFiles));
        }

        SortedMap<String, byte[]> files = new TreeMap<>();
        for (Map.Entry<String, byte[]> e : staticPack.entrySet()) files.put(e.getKey(), e.getValue());
        files.put("pack.mcmeta", json(mcmeta(settings)));
        String assets = "assets/" + Settings.NAMESPACE + "/";

        for (Map.Entry<String, BbModel> entry : models.entrySet()) {
            BbModel model = entry.getValue();
            for (Texture t : model.textures) {
                files.put(assets + "textures/item/" + model.id + "/" + t.key + ".png", t.png);
                JsonObject mcmeta = ItemModelWriter.mcmeta(t);
                if (mcmeta != null) files.put(assets + "textures/item/" + model.id + "/" + t.key + ".png.mcmeta", json(mcmeta));
            }
            for (Bone bone : model.bones) {
                for (boolean emissive : new boolean[] {false, true}) {
                    if (!ItemModelWriter.hasFaces(model, bone, emissive)) continue;
                    String name = bone.key + (emissive ? "_e" : "");
                    files.put(assets + "models/item/" + model.id + "/" + name + ".json", json(ItemModelWriter.model(model, bone, emissive)));
                    files.put(assets + "items/" + model.id + "/" + name + ".json", json(ItemModelWriter.definition(model, bone, emissive)));
                }
            }
        }

        addSounds(files, staticPack, soundFiles, settings);
        files.put(assets + "shaders/include/scp049_caption_config.glsl", captionConfig(settings).getBytes(StandardCharsets.UTF_8));
        TextShader.addTo(files, vanillaVsh, vanillaFsh);

        // unzipped folder, then the zip
        Path folder = generated.resolve("pack");
        deleteTree(folder);
        for (Map.Entry<String, byte[]> e : files.entrySet()) {
            Path target = folder.resolve(e.getKey());
            Files.createDirectories(target.getParent());
            Files.write(target, e.getValue());
        }
        byte[] zip = DeterministicZip.write(files, true);
        Files.write(zipPath, zip);
        String sha1 = Hashing.sha1Hex(zip);
        Files.writeString(generated.resolve("pack.sha1"), sha1 + "\n");
        Files.writeString(inputsPath, fingerprint + "\n");
        return new Result(zip, sha1, true, warnings, soundNames(soundFiles));
    }

    private static Map<String, byte[]> readSounds(Path dir) throws IOException {
        Map<String, byte[]> out = new TreeMap<>();
        if (!Files.isDirectory(dir)) return out;
        try (Stream<Path> list = Files.list(dir)) {
            for (Path p : (Iterable<Path>) list.sorted()::iterator) {
                if (!Files.isRegularFile(p)) continue;
                String name = p.getFileName().toString();
                if (name.startsWith(".")) continue;
                if (!SOUND_FILE.matcher(name).matches())
                    throw new IOException("sounds/" + name + " is not a valid sound file name: expected one of " + SOUND_NAMES + ", optionally followed by a number, with the extension .ogg (idle.ogg, idle_1.ogg, idle_2.ogg...)");
                byte[] data = Files.readAllBytes(p);
                if (data.length < 4 || data[0] != 'O' || data[1] != 'g' || data[2] != 'g' || data[3] != 'S')
                    throw new IOException("sounds/" + name + " is not an Ogg file (Minecraft only plays Ogg Vorbis)");
                out.put(name, data);
            }
        }
        return out;
    }

    private static List<String> soundNames(Map<String, byte[]> soundFiles) {
        List<String> names = new ArrayList<>();
        for (String file : soundFiles.keySet()) {
            Matcher m = SOUND_FILE.matcher(file);
            if (m.matches() && !names.contains(m.group(1))) names.add(m.group(1));
        }
        return names;
    }

    private static void addSounds(SortedMap<String, byte[]> files, Map<String, byte[]> staticPack, Map<String, byte[]> soundFiles, Settings settings) throws IOException {
        String path = "assets/" + Settings.NAMESPACE + "/sounds.json";
        byte[] own = staticPack.get(path);
        if (own == null) throw new IOException("the plugin jar has no " + path + " (the voice sounds)");
        JsonObject root = JsonParser.parseString(new String(own, StandardCharsets.UTF_8)).getAsJsonObject();
        Map<String, JsonArray> events = new TreeMap<>();
        for (Map.Entry<String, byte[]> e : soundFiles.entrySet()) {
            Matcher m = SOUND_FILE.matcher(e.getKey());
            m.matches();
            String stem = e.getKey().substring(0, e.getKey().length() - 4);
            files.put("assets/" + Settings.NAMESPACE + "/sounds/custom/" + stem + ".ogg", e.getValue());
            JsonObject sound = new JsonObject();
            sound.addProperty("name", Settings.NAMESPACE + ":custom/" + stem);
            sound.addProperty("attenuation_distance", (int) Math.round(settings.soundRange));
            events.computeIfAbsent("sound." + m.group(1), k -> new JsonArray()).add(sound);
        }
        for (Map.Entry<String, JsonArray> e : events.entrySet()) {
            JsonObject event = new JsonObject();
            event.add("sounds", e.getValue());
            root.add(e.getKey(), event);
        }
        files.put(path, json(root));
    }

    static JsonObject mcmeta(Settings settings) {
        JsonObject pack = new JsonObject();
        pack.addProperty("description", settings.packDescription);
        pack.addProperty("pack_format", settings.formatMin);
        pack.addProperty("min_format", settings.formatMin);
        pack.addProperty("max_format", settings.formatMax);
        JsonObject root = new JsonObject();
        root.add("pack", pack);
        return root;
    }

    /** The caption look, in the shader's own language (see scp049_text_vertex.glsl). */
    static String captionConfig(Settings s) {
        double r = ((s.captionColor >> 16) & 255) / 255.0, g = ((s.captionColor >> 8) & 255) / 255.0, b = (s.captionColor & 255) / 255.0;
        return "// Written by the plugin from config.yml (captions.*).\n"
            + "const float SCP049_CAPTION_SCALE = " + glsl(s.captionScale) + ";\n"
            + "const float SCP049_CAPTION_BOTTOM = " + glsl(s.captionBottom) + ";\n"
            + "const float SCP049_CAPTION_BG_ALPHA = " + glsl(s.captionBgAlpha) + ";\n"
            + "const vec3  SCP049_CAPTION_COLOR = vec3(" + glsl(r) + ", " + glsl(g) + ", " + glsl(b) + ");\n";
    }

    private static String glsl(double v) { return String.format(java.util.Locale.ROOT, "%.4f", v); }

    private static String fingerprint(String version, Settings s, Map<String, BbModel> models, Map<String, byte[]> sounds, Map<String, byte[]> staticPack,
                                      String vsh, String fsh) {
        var digest = Hashing.sha256();
        update(digest, "scp049-pack-v1|" + version + "|" + s.formatMin + "|" + s.formatMax + "|" + s.packDescription + "|" + captionConfig(s) + "|" + s.signMode + "|" + s.soundRange);
        for (Map.Entry<String, BbModel> e : new TreeMap<>(models).entrySet()) {
            update(digest, "model|" + e.getKey() + "|" + e.getValue().fileName);
            for (Texture t : e.getValue().textures) { update(digest, t.key + "|" + t.uvWidth + "|" + t.uvHeight + "|" + t.emissive + "|" + t.frameTime); digest.update(t.png); }
            // the geometry: every bone with its cubes, so an edit of a cube changes the fingerprint even when textures do not
            for (Bone bone : e.getValue().bones) {
                update(digest, bone.key + "|" + java.util.Arrays.toString(bone.centre) + "|" + bone.fit);
                for (var cube : bone.cubes) {
                    update(digest, java.util.Arrays.toString(cube.from) + java.util.Arrays.toString(cube.to) + java.util.Arrays.toString(cube.origin)
                        + java.util.Arrays.toString(cube.rotation) + cube.inflate);
                    cube.faces.forEach((dir, f) -> update(digest, dir + java.util.Arrays.toString(f.uv()) + f.texture() + f.rotation()));
                }
            }
        }
        for (Map.Entry<String, byte[]> e : sounds.entrySet()) { update(digest, "sound|" + e.getKey()); digest.update(e.getValue()); }
        for (Map.Entry<String, byte[]> e : new TreeMap<>(staticPack).entrySet()) { update(digest, "static|" + e.getKey()); digest.update(e.getValue()); }
        update(digest, vsh);
        update(digest, fsh);
        return java.util.HexFormat.of().formatHex(digest.digest());
    }

    private static void update(java.security.MessageDigest d, String s) { d.update(s.getBytes(StandardCharsets.UTF_8)); d.update((byte) 0); }

    private static byte[] json(JsonElement e) { return GSON.toJson(e).getBytes(StandardCharsets.UTF_8); }

    private static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root)) return;
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path p : (Iterable<Path>) walk.sorted(java.util.Comparator.reverseOrder())::iterator) Files.delete(p);
        }
    }
}
