package fi.alavesa.scp049.pack;

import fi.alavesa.scp049.Scp049Plugin;
import fi.alavesa.scp049.bbmodel.BbModel;
import fi.alavesa.scp049.bbmodel.BbModelParser;
import fi.alavesa.scp049.bbmodel.ModelException;
import fi.alavesa.scp049.config.Settings;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.io.IOException;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * Reads the models, builds the pack, hosts it and sends it. Everything slow runs on a worker thread; the result is
 * handed back on the server thread. The pack is sent as an OPTIONAL pack: nothing else in the plugin depends on a
 * player having accepted it.
 */
public final class PackService {

    /** The pack's identity on the client: a re-send with the same id replaces the old copy. */
    public static final UUID PACK_ID = UUID.nameUUIDFromBytes("scp049:pack".getBytes(StandardCharsets.UTF_8));
    public static final String MODEL_ROLES_HELP = "scp049, classd, security, scientist";

    /** The state after a build. */
    public record Snapshot(Map<String, BbModel> models, String sha1, byte[] zip, boolean rebuilt, List<String> soundNames) { }

    private final Scp049Plugin plugin;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "SCP049-pack-build");
        t.setDaemon(true);
        return t;
    });
    private PackServer server;
    private volatile Snapshot snapshot;
    private String url = "";

    public PackService(Scp049Plugin plugin) { this.plugin = plugin; }

    public Snapshot snapshot() { return snapshot; }

    /** The URL clients download from; empty before the first build finished. */
    public String url() { return url; }

    /** Starts the HTTP server (server thread). */
    public void start(Settings s) throws IOException {
        server = new PackServer(s.bindAddress, s.httpPort);
        String host = host(s);
        plugin.getLogger().info("Resource pack server listening on " + s.bindAddress + ":" + s.httpPort + "; clients download http://" + host + ":" + s.httpPort + "/pack.zip");
        plugin.getLogger().info("Firewall: TCP port " + s.httpPort + " must be reachable by players (open it in the host's firewall / port forwarding).");
    }

    public void stop() {
        if (server != null) server.stop();
        worker.shutdownNow();
    }

    /**
     * Re-reads the models and sounds, rebuilds the pack when an input changed and serves it. The future completes on a
     * worker thread; hop to the server thread before touching Bukkit.
     */
    public CompletableFuture<Snapshot> rebuild(Settings s) {
        Path data = plugin.getDataFolder().toPath();
        String version = plugin.getPluginMeta().getVersion();
        return CompletableFuture.supplyAsync(() -> {
            try {
                Map<String, BbModel> models = loadModels(data, s);
                Map<String, byte[]> staticPack = staticPack();
                String vsh = resource("shaders/vanilla_text.vsh"), fsh = resource("shaders/vanilla_text.fsh");
                PackBuilder.Result r = PackBuilder.build(data, s, version, models, staticPack, vsh, fsh);
                Snapshot snap = new Snapshot(models, r.sha1(), r.zip(), r.rebuilt(), r.soundNames());
                if (server != null) server.serve(r.zip());
                this.url = "http://" + host(s) + ":" + s.httpPort + "/pack.zip?v=" + r.sha1();
                this.snapshot = snap;
                return snap;
            } catch (IOException e) {
                throw new java.util.concurrent.CompletionException(e);
            }
        }, worker);
    }

    /** Sends the pack to a player as an optional pack. Server thread. */
    public void send(Player player) {
        Snapshot snap = snapshot;
        if (snap == null) {
            plugin.getLogger().severe("Cannot send the resource pack to " + player.getName() + ": the pack has not been built (see the earlier errors).");
            return;
        }
        player.setResourcePack(PACK_ID, url, HexFormat.of().parseHex(snap.sha1()), plugin.settings().packPrompt.isEmpty() ? null : Component.text(plugin.settings().packPrompt), false);
    }

    public void sendToAll() {
        for (Player p : Bukkit.getOnlinePlayers()) send(p);
    }

    // ------------------------------------------------------------------ inputs

    /** Reads models/*.bbmodel for the four roles; a model that cannot be read is reported and left out. */
    private Map<String, BbModel> loadModels(Path data, Settings s) throws IOException {
        Map<String, String> files = new LinkedHashMap<>();
        files.put("scp049", s.modelScp049);
        files.put("classd", s.modelClassd);
        files.put("security", s.modelSecurity);
        files.put("scientist", s.modelScientist);
        Map<String, BbModel> out = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : files.entrySet()) {
            Path file = data.resolve("models").resolve(e.getValue() + ".bbmodel");
            if (!Files.isRegularFile(file)) {
                plugin.getLogger().severe("Model '" + e.getKey() + "': " + file + " does not exist. Put the Blockbench file there and run /049 models reload.");
                continue;
            }
            try {
                BbModel model = BbModelParser.parse(e.getKey(), file.getFileName().toString(), Files.readString(file), s.signMode);
                for (String w : model.warnings) plugin.getLogger().warning("Model " + model.fileName + ": " + w);
                if (s.debug) for (String n : model.notes) plugin.getLogger().info("[debug] Model " + model.fileName + ": " + n);
                requireAnimations(model);
                out.put(e.getKey(), model);
            } catch (ModelException ex) {
                plugin.getLogger().severe("Model '" + e.getKey() + "': " + ex.getMessage());
            }
        }
        return out;
    }

    private void requireAnimations(BbModel model) {
        for (String name : new String[] {"idle", "walk", "attack"}) {
            if (model.animation(name) == null)
                plugin.getLogger().severe("Model " + model.fileName + " has no animation called '" + name + "' (exactly idle, walk and attack are used); that animation will not play.");
        }
    }

    /** The plugin's own pack files (font, voice sounds, boss bar sprites, shader includes), path in the pack -> bytes. */
    private Map<String, byte[]> staticPack() throws IOException {
        Map<String, byte[]> out = new LinkedHashMap<>();
        try (JarFile jar = new JarFile(plugin.jarFile())) {
            for (JarEntry entry : Collections.list(jar.entries())) {
                String name = entry.getName();
                if (entry.isDirectory() || !name.startsWith("pack/")) continue;
                try (var in = jar.getInputStream(entry)) { out.put(name.substring("pack/".length()), in.readAllBytes()); }
            }
        }
        if (out.isEmpty()) throw new IOException("the plugin jar contains no pack/ files");
        return out;
    }

    private String resource(String path) throws IOException {
        try (var in = plugin.getResource(path)) {
            if (in == null) throw new IOException("the plugin jar has no " + path);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** resource-pack.public-host, else server-ip, else this machine's first site-local address. */
    private String host(Settings s) {
        if (!s.publicHost.isBlank()) return s.publicHost;
        String ip = Bukkit.getIp();
        if (ip != null && !ip.isBlank()) return ip;
        try {
            for (NetworkInterface nic : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!nic.isUp() || nic.isLoopback()) continue;
                for (InetAddress a : Collections.list(nic.getInetAddresses())) {
                    if (a instanceof java.net.Inet4Address && a.isSiteLocalAddress()) return a.getHostAddress();
                }
            }
        } catch (java.net.SocketException e) {
            throw new java.io.UncheckedIOException("cannot read the network interfaces to find the public host; set resource-pack.public-host", e);
        }
        throw new java.io.UncheckedIOException("cannot work out the public host of this server; set resource-pack.public-host", new IOException("no site-local IPv4 address"));
    }
}
