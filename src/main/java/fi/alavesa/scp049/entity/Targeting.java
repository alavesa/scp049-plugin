package fi.alavesa.scp049.entity;

import org.bukkit.FluidCollisionMode;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

/** Who may be targeted, and what can be seen. Server thread only. */
public final class Targeting {

    private Targeting() { }

    /** Survival and adventure players that are alive and online. */
    public static boolean valid(Player p) {
        return p != null && p.isOnline() && !p.isDead() && (p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE);
    }

    /**
     * True when no light-blocking block lies between the two points. Blocks you can see through (glass, leaves, fences,
     * grass...) do not count; the ray continues behind them.
     */
    public static boolean lineOfSight(Location from, Location to) {
        World world = from.getWorld();
        if (world != to.getWorld()) return false;
        Vector dir = to.toVector().subtract(from.toVector());
        double distance = dir.length();
        if (distance < 1e-6) return true;
        dir.multiply(1 / distance);
        Location start = from.clone();
        double left = distance;
        for (int i = 0; i < 12 && left > 0.01; i++) {
            RayTraceResult hit = world.rayTraceBlocks(start, dir, left, FluidCollisionMode.NEVER, true);
            if (hit == null || hit.getHitBlock() == null) return true;
            Block block = hit.getHitBlock();
            if (block.getType().isOccluding()) return false;
            double travelled = hit.getHitPosition().distance(start.toVector()) + 0.05;
            left -= travelled;
            start = start.add(dir.clone().multiply(travelled));
        }
        return true;
    }

    /** Horizontal bearing from {@code from} to {@code to} as a Minecraft yaw (0 = south, 90 = west). */
    public static double yawTo(Location from, Location to) {
        return Math.toDegrees(Math.atan2(-(to.getX() - from.getX()), to.getZ() - from.getZ()));
    }

    /** Distance in the horizontal plane. */
    public static double flat(Location a, Location b) {
        return Math.hypot(a.getX() - b.getX(), a.getZ() - b.getZ());
    }
}
