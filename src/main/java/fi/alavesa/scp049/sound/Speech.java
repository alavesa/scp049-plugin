package fi.alavesa.scp049.sound;

import fi.alavesa.scp049.Scp049Plugin;
import fi.alavesa.scp049.config.Settings;
import fi.alavesa.scp049.entity.Scp049;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.entity.Player;

/**
 * What {@code /049 say} does: the line goes to chat as {@code <SCP-049> text} (players within chat.range), onto the
 * screen as a caption and out loud as text-to-speech (players within captions.range who have captions on).
 */
public final class Speech {

    private final Scp049Plugin plugin;

    public Speech(Scp049Plugin plugin) { this.plugin = plugin; }

    public void say(Scp049 scp, String text) {
        Settings s = plugin.settings();
        Location at = scp.location();
        if (s.chatEnabled) {
            Component line = Component.text("<SCP-049> ", NamedTextColor.GOLD).append(Component.text(text, NamedTextColor.WHITE));
            double r2 = s.chatRange * s.chatRange;
            for (Player p : at.getWorld().getPlayers()) if (p.getLocation().distanceSquared(at) <= r2) p.sendMessage(line);
        }
        double r2 = s.captionRange * s.captionRange;
        for (Player p : at.getWorld().getPlayers()) {
            if (!plugin.captionPrefs().wants(p) || p.getLocation().distanceSquared(at) > r2) continue;
            plugin.captions().say(p, text, () -> plugin.actors().scp() == null ? null : plugin.actors().scp().location());
        }
    }
}
