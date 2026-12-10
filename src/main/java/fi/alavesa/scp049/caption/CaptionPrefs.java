package fi.alavesa.scp049.caption;

import fi.alavesa.scp049.Scp049Plugin;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** The per-player caption switch (/049 captions on|off). On by default; saved to players.yml, off the server thread. */
public final class CaptionPrefs {

    private final Scp049Plugin plugin;
    private final Map<UUID, Boolean> values = new HashMap<>();

    public CaptionPrefs(Scp049Plugin plugin) { this.plugin = plugin; }

    /** Reads players.yml; call during startup (before any player can say anything). */
    public void load() {
        Path file = plugin.getDataFolder().toPath().resolve("players.yml");
        if (!Files.isRegularFile(file)) return;
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file.toFile());
        var section = yaml.getConfigurationSection("captions");
        if (section == null) return;
        for (String key : section.getKeys(false)) {
            try {
                values.put(UUID.fromString(key), section.getBoolean(key));
            } catch (IllegalArgumentException e) {
                plugin.getLogger().severe("players.yml: '" + key + "' is not a player UUID");
            }
        }
    }

    /** True when the player has not switched captions off. */
    public boolean enabled(UUID id) { return values.getOrDefault(id, true); }

    /** Captions on, permitted (scp049.captions) and enabled in config.yml. */
    public boolean wants(Player p) { return plugin.settings().captionsEnabled && p.hasPermission("scp049.captions") && enabled(p.getUniqueId()); }

    public void set(UUID id, boolean on) {
        values.put(id, on);
        YamlConfiguration yaml = new YamlConfiguration();
        for (Map.Entry<UUID, Boolean> e : values.entrySet()) yaml.set("captions." + e.getKey(), e.getValue());
        String text = yaml.saveToString();
        Path file = plugin.getDataFolder().toPath().resolve("players.yml");
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                Files.writeString(file, text);
            } catch (IOException e) {
                plugin.getLogger().severe("Cannot save " + file + ": " + e);
            }
        });
    }
}
