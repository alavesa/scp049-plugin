package fi.alavesa.scp049.sound;

import fi.alavesa.scp049.Scp049Plugin;
import fi.alavesa.scp049.config.Settings;
import fi.alavesa.scp049.entity.Scp049;
import fi.alavesa.scp049.pack.PackService;
import org.bukkit.Location;
import org.bukkit.SoundCategory;

import java.util.HashMap;
import java.util.Map;

/**
 * {@code /049 sound <name>}: plays the sound event {@code scp049:sound.<name>} at SCP-049. The pack's sounds.json lists
 * every sounds/<name>*.ogg file as a variant of that event and the client picks one at random. A name cannot be
 * played again within sounds.cooldown-seconds.
 */
public final class SoundPlayer {

    private final Scp049Plugin plugin;
    private final Map<String, Long> last = new HashMap<>();

    public SoundPlayer(Scp049Plugin plugin) { this.plugin = plugin; }

    /** @return false when the cooldown swallowed it */
    public boolean play(Scp049 scp, String name) {
        Settings s = plugin.settings();
        long now = System.currentTimeMillis();
        Long before = last.get(name);
        if (before != null && now - before < s.soundCooldown * 1000) return false;
        last.put(name, now);
        PackService.Snapshot pack = plugin.packs().snapshot();
        if (pack == null || !pack.soundNames().contains(name))
            plugin.getLogger().severe("sounds/ has no " + name + ".ogg (or " + name + "_1.ogg ...): the event scp049:sound." + name + " is not in the pack, so clients play nothing.");
        Location at = scp.location().add(0, 1, 0);
        at.getWorld().playSound(at, Settings.NAMESPACE + ":sound." + name, SoundCategory.HOSTILE, s.soundVolume, s.soundPitch);
        return true;
    }
}
