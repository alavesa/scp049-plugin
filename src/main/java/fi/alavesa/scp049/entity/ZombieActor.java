package fi.alavesa.scp049.entity;

import fi.alavesa.scp049.Scp049Plugin;
import fi.alavesa.scp049.bbmodel.BbModel;
import fi.alavesa.scp049.config.Settings;
import org.bukkit.Location;
import org.bukkit.entity.Player;

/**
 * A cured patient: a killable zombie with simple, plugin-written chase-and-attack logic (no vanilla AI, no goals).
 * <ul>
 *   <li>target: the nearest valid player within zombies.sight-range that it has a line of sight to (re-checked every 5 ticks);</li>
 *   <li>it walks straight towards the target at zombies.speed; the shared {@link MovementController} jumps over a one
 *       block obstacle, sidesteps when blocked and opens doors;</li>
 *   <li>within zombies.attack-range and off cooldown it plays {@code attack} and deals zombies.damage.</li>
 * </ul>
 * It never targets SCP-049 or other zombies, and it does not make zombies out of the players it hurts.
 */
public final class ZombieActor extends Actor {

    private static final int RETARGET_TICKS = 5;

    private Player target;
    private int tick;
    private long nextAttackMillis;

    public ZombieActor(Scp049Plugin plugin, Location at, BbModel model) {
        super(plugin, at, model, false, plugin.settings().zombieHealth, true, true);
    }

    @Override
    public String kind() { return "zombie"; }

    @Override
    protected void behave() {
        Settings s = plugin.settings();
        if (tick++ % RETARGET_TICKS == 0) target = findTarget(s);
        if (target == null || !Targeting.valid(target) || target.getWorld() != body.getWorld()) {
            target = null;
            move.stop();
            return;
        }
        Location me = body.getLocation(), them = target.getLocation();
        double flat = Targeting.flat(me, them);
        move.setTargetYaw(Targeting.yawTo(me, them));
        if (flat > s.zombieAttackRange * 0.8) move.walk(Targeting.yawTo(me, them), s.zombieSpeed, Double.MAX_VALUE);
        else move.stop();
        long now = System.currentTimeMillis();
        double dy = them.getY() - me.getY();
        if (flat <= s.zombieAttackRange && dy > -1.8 && dy < s.hitboxHeight && now >= nextAttackMillis && !move.turning()) {
            nextAttackMillis = now + (long) (s.zombieCooldown * 1000);
            playAttack();
            target.damage(s.zombieDamage, body);
        }
    }

    private Player findTarget(Settings s) {
        Location eye = eye();
        Player best = null;
        double bestDistance = s.zombieSight * s.zombieSight;
        for (Player p : body.getWorld().getPlayers()) {
            if (!Targeting.valid(p)) continue;
            double d = p.getLocation().distanceSquared(eye);
            if (d > bestDistance) continue;
            if (!Targeting.lineOfSight(eye, p.getEyeLocation())) continue;
            best = p;
            bestDistance = d;
        }
        return best;
    }
}
