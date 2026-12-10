package fi.alavesa.scp049.entity;

import fi.alavesa.scp049.config.Settings;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Openable;
import org.bukkit.block.data.type.Door;
import org.bukkit.entity.Mob;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Walks a body around. One controller per body, shared by SCP-049 and the zombies; only the behaviour on top differs.
 * <p>
 * The body is a vanilla mob with no AI, so the server does the physics: gravity, solid-block collision, the 0.6 step
 * height (slabs and stairs). The controller only sets the horizontal velocity every tick (blocks per tick) and the
 * vertical one for a jump (0.42 = 1.25 blocks). Nothing flies and nothing clips through blocks.
 * <p>
 * Speed: {@code speed} runs from 0.1 to 1.0 and 1.0 means {@code movement.max-blocks-per-second}. Yaw turns at
 * {@code movement.turn-rate} degrees per second; the body and the head turn together.
 * <p>
 * Server thread only.
 */
public final class MovementController {

    private final Settings s;
    private final Mob body;
    private final boolean autoJump, autoSidestep;

    private double yaw, targetYaw;
    private boolean moving;
    private double moveYaw, speedValue, stepLimit = Double.MAX_VALUE;
    private double measuredBps;
    private Location lastPos;
    private int stuckTicks, freezeTicks, jumpCooldown, sidestepTicks, sidestepSign = 1, knockbackTicks;

    /** A door this controller opened, to be closed behind it. */
    private record OpenedDoor(Block block, long tick) { }
    private final List<OpenedDoor> opened = new ArrayList<>();
    private long tick;

    /**
     * @param autoJump     jump over a one block obstacle on the way (zombies); SCP-049 leaves that to the AI
     * @param autoSidestep go round an obstacle that cannot be jumped (zombies)
     */
    public MovementController(Settings settings, Mob body, boolean autoJump, boolean autoSidestep) {
        this.s = settings;
        this.body = body;
        this.autoJump = autoJump;
        this.autoSidestep = autoSidestep;
        this.yaw = this.targetYaw = body.getLocation().getYaw();
        this.lastPos = body.getLocation();
    }

    // ------------------------------------------------------------------ intents

    /** Face this yaw (Minecraft degrees), turning at the configured rate. */
    public void setTargetYaw(double yaw) { this.targetYaw = wrap(yaw); }

    public double yaw() { return yaw; }

    public double targetYaw() { return targetYaw; }

    /** True while the body is still turning towards the target yaw. */
    public boolean turning() { return Math.abs(wrap(targetYaw - yaw)) > 0.5; }

    /**
     * Walk along {@code heading} (Minecraft yaw, independent of where the body faces).
     *
     * @param speed 0.1 to 1.0
     * @param remainingBlocks the step stops exactly this far from now (so a command ends on the block it asked for)
     */
    public void walk(double heading, double speed, double remainingBlocks) {
        this.moving = true;
        this.moveYaw = heading;
        this.speedValue = speed;
        this.stepLimit = remainingBlocks;
    }

    public void stop() {
        moving = false;
        stuckTicks = 0;
        sidestepTicks = 0;
    }

    public boolean moving() { return moving; }

    /** Jumps when standing on the ground. */
    public boolean jump() {
        if (!body.isOnGround() || jumpCooldown > 0) return false;
        Vector v = body.getVelocity();
        body.setVelocity(new Vector(v.getX(), s.jumpVelocity, v.getZ()));
        jumpCooldown = 8;
        return true;
    }

    public boolean onGround() { return body.isOnGround(); }

    /** Stands still for this many ticks, whatever else is asked. */
    public void freeze(int ticks) { freezeTicks = Math.max(freezeTicks, ticks); }

    public boolean frozen() { return freezeTicks > 0; }

    /** A hit: leave the velocity to the server for a moment so the knockback is normal. */
    public void knockback() { knockbackTicks = 8; }

    /** Actual horizontal speed on the 0..1 scale (1 = max-blocks-per-second). */
    public double currentSpeed() { return measuredBps / s.maxBlocksPerSecond; }

    /** True when it has been trying to walk but not getting anywhere for movement.stuck-seconds. */
    public boolean blocked() { return stuckTicks >= Math.max(1, Math.round(s.stuckSeconds * 20)); }

    /** Forgets the stuck counter (a new command starts fresh). */
    public void clearBlocked() { stuckTicks = 0; }

    // ------------------------------------------------------------------ the tick

    public void tick() {
        tick++;
        if (jumpCooldown > 0) jumpCooldown--;
        Location now = body.getLocation();

        // measured speed from the real displacement
        if (lastPos.getWorld() == now.getWorld()) {
            double dx = now.getX() - lastPos.getX(), dz = now.getZ() - lastPos.getZ();
            double bps = Math.sqrt(dx * dx + dz * dz) * 20;
            measuredBps += (bps - measuredBps) * 0.5;
        } else {
            measuredBps = 0;
        }
        double travelled = lastPos.getWorld() == now.getWorld() ? Math.hypot(now.getX() - lastPos.getX(), now.getZ() - lastPos.getZ()) : 0;
        lastPos = now;

        // turning
        double diff = wrap(targetYaw - yaw), step = s.turnRate / 20.0;
        yaw = wrap(yaw + Math.max(-step, Math.min(step, diff)));
        body.setRotation((float) yaw, 0f);

        Vector v = body.getVelocity();
        if (freezeTicks > 0) {
            freezeTicks--;
            body.setVelocity(new Vector(0, v.getY(), 0));
            stuckTicks = 0;
            closeDoors(now);
            return;
        }
        if (knockbackTicks > 0) {
            knockbackTicks--;
            stuckTicks = 0;
            return;                                     // the server's own knockback motion
        }
        if (!moving) {
            body.setVelocity(new Vector(0, v.getY(), 0));
            closeDoors(now);
            return;
        }

        double heading = moveYaw;
        if (sidestepTicks > 0) {
            sidestepTicks--;
            heading = moveYaw + 70 * sidestepSign;
        }
        double bps = Math.min(speedValue * s.maxBlocksPerSecond, stepLimit * 20);
        double perTick = bps / 20.0;
        double rad = Math.toRadians(heading);
        body.setVelocity(new Vector(-Math.sin(rad) * perTick, v.getY(), Math.cos(rad) * perTick));

        // progress: it should cover most of what it was told to
        if (perTick > 0.01 && travelled < perTick * 0.25 && body.isOnGround()) stuckTicks++;
        else if (travelled >= perTick * 0.25) stuckTicks = 0;

        if (s.autoOpenDoors) openDoorsAhead(now, rad);
        closeDoors(now);

        if (stuckTicks >= 3 && autoJump && body.isOnGround() && jumpCooldown == 0 && canJumpOver(now, rad)) {
            jump();
            stuckTicks = 0;
        } else if (stuckTicks >= 8 && autoSidestep && sidestepTicks == 0) {
            sidestepSign = -sidestepSign;
            sidestepTicks = 12;
            stuckTicks = 0;
        }
    }

    // ------------------------------------------------------------------ obstacles and doors

    /** True when the block ahead at foot level is solid and there is room for the body above it (a one block ledge). */
    private boolean canJumpOver(Location at, double rad) {
        double dx = -Math.sin(rad) * 0.8, dz = Math.cos(rad) * 0.8;
        Block feet = at.getWorld().getBlockAt((int) Math.floor(at.getX() + dx), at.getBlockY(), (int) Math.floor(at.getZ() + dz));
        return !feet.isPassable() && feet.getRelative(0, 1, 0).isPassable() && feet.getRelative(0, 2, 0).isPassable() && feet.getRelative(0, 3, 0).isPassable();
    }

    private void openDoorsAhead(Location at, double rad) {
        for (double d : new double[] {0.6, 1.0}) {
            double x = at.getX() - Math.sin(rad) * d, z = at.getZ() + Math.cos(rad) * d;
            for (int dy = 0; dy <= 1; dy++) {
                Block b = at.getWorld().getBlockAt((int) Math.floor(x), at.getBlockY() + dy, (int) Math.floor(z));
                if (!isHandOpenable(b)) continue;
                Openable data = (Openable) b.getBlockData();
                if (data.isOpen()) continue;
                setOpen(b, true);
                opened.add(new OpenedDoor(b, tick));
            }
        }
    }

    /** Wooden doors, trapdoors and fence gates; iron ones do not open by hand. */
    private static boolean isHandOpenable(Block b) {
        Material m = b.getType();
        if (m == Material.IRON_DOOR || m == Material.IRON_TRAPDOOR) return false;
        return b.getBlockData() instanceof Openable;
    }

    private void closeDoors(Location at) {
        for (Iterator<OpenedDoor> it = opened.iterator(); it.hasNext(); ) {
            OpenedDoor d = it.next();
            if (!d.block().getWorld().equals(at.getWorld())) { it.remove(); continue; }
            if (tick - d.tick() < 20) continue;
            double dx = d.block().getX() + 0.5 - at.getX(), dz = d.block().getZ() + 0.5 - at.getZ();
            if (dx * dx + dz * dz < 2.5 * 2.5) continue;           // still next to it: leave it open
            if (isHandOpenable(d.block()) && ((Openable) d.block().getBlockData()).isOpen()) setOpen(d.block(), false);
            it.remove();
        }
    }

    private static void setOpen(Block b, boolean open) {
        BlockData data = b.getBlockData();
        ((Openable) data).setOpen(open);
        b.setBlockData(data);
        if (data instanceof Door door) {
            Block other = b.getRelative(0, door.getHalf() == Bisected.Half.BOTTOM ? 1 : -1, 0);
            if (other.getBlockData() instanceof Door otherDoor) {
                otherDoor.setOpen(open);
                other.setBlockData(otherDoor);
            }
        }
        b.getWorld().playSound(b.getLocation().add(0.5, 0.5, 0.5), open ? Sound.BLOCK_WOODEN_DOOR_OPEN : Sound.BLOCK_WOODEN_DOOR_CLOSE, 0.6f, 1f);
    }

    /** Closes every door this body opened (despawn). */
    public void closeAllDoors() {
        for (OpenedDoor d : opened) if (isHandOpenable(d.block()) && ((Openable) d.block().getBlockData()).isOpen()) setOpen(d.block(), false);
        opened.clear();
    }

    /** Wraps degrees into [-180, 180). */
    public static double wrap(double deg) {
        double d = deg % 360;
        if (d >= 180) d -= 360;
        if (d < -180) d += 360;
        return d;
    }
}
