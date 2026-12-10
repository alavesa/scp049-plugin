package fi.alavesa.scp049.entity;

import fi.alavesa.scp049.config.Settings;
import org.bukkit.Location;
import org.bukkit.entity.Player;

/**
 * What SCP-049 sees: the nearest valid player within sight.range, inside sight.fov of where it looks, with a clear line
 * of sight from its eye (blocks you can see through do not block it). The range is halved when the player sneaks and,
 * with sight.darkness-penalty, shrinks in the dark. Zombies are never seen.
 */
public final class Sight {

    /** @param distance blocks; @param angle degrees from where SCP-049 faces, negative = left, positive = right */
    public record Seen(Player player, double distance, double angle) { }

    private Sight() { }

    public static Seen look(Scp049 scp, Settings s) {
        Location eye = scp.eye();
        double facing = scp.movement().yaw();
        Seen best = null;
        for (Player p : eye.getWorld().getPlayers()) {
            if (!Targeting.valid(p)) continue;
            Location at = p.getLocation();
            double distance = at.clone().add(0, 0.9, 0).distance(eye);
            double range = s.sightRange;
            if (p.isSneaking()) range *= 0.5;
            if (s.darknessPenalty) range *= 0.35 + 0.65 * Math.min(15, Math.max(0, at.getBlock().getLightLevel())) / 15.0;
            if (distance > range || (best != null && distance >= best.distance())) continue;
            double angle = MovementController.wrap(Targeting.yawTo(eye, at) - facing);
            if (Math.abs(angle) > s.sightFov / 2) continue;
            if (!Targeting.lineOfSight(eye, p.getEyeLocation()) && !Targeting.lineOfSight(eye, at.clone().add(0, 0.5, 0))) continue;
            best = new Seen(p, distance, angle);
        }
        return best;
    }
}
