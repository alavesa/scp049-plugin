package fi.alavesa.scp049.entity;

import fi.alavesa.scp049.Scp049Plugin;
import fi.alavesa.scp049.config.Settings;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Zombie;
import org.bukkit.persistence.PersistentDataType;

/**
 * The invisible, silent, goal-less body that gives an actor its hitbox.
 * <p>
 * Base entity: a vanilla {@link Zombie}. Its default hitbox (0.6 x 1.95) is close to the configured one and, scaled with
 * the SCALE attribute, matches the configured height; its AI is the only thing removed (no goals, no targets, not
 * "aware"), while the server keeps doing the physics - gravity, collisions, step height, knockback. Zombie-specific
 * behaviour that could interfere is switched off: it does not burn in daylight, break doors, pick up items, call
 * reinforcements or drown into a Drowned (see {@link ActorListener}).
 */
final class Body {

    private Body() { }

    static Zombie spawn(Scp049Plugin plugin, Location at, boolean invulnerable, double health, String actorId) {
        Settings s = plugin.settings();
        return at.getWorld().spawn(at, Zombie.class, false, z -> {
            // persistent: a mob that is not would despawn whenever no player is within 128 blocks. It is removed on shutdown, and
            // ActorListener removes any left over from a crash when its chunk loads.
            z.setPersistent(true);
            z.setSilent(true);
            z.setInvisible(true);
            z.setCollidable(false);
            z.setCanPickupItems(false);
            z.setAdult();
            z.setShouldBurnInDay(false);
            z.setCanBreakDoors(false);
            z.setLootTable(null);
            z.getEquipment().clear();
            z.setAware(false);
            z.setTarget(null);
            Bukkit.getMobGoals().removeAllGoals(z);
            z.setInvulnerable(invulnerable);
            z.setRotation(at.getYaw(), 0f);
            attribute(z, Attribute.SCALE, s.bodyScale());
            attribute(z, Attribute.STEP_HEIGHT, s.stepHeight);
            attribute(z, Attribute.SPAWN_REINFORCEMENTS, 0);
            attribute(z, Attribute.MAX_HEALTH, health);
            attribute(z, Attribute.KNOCKBACK_RESISTANCE, invulnerable ? 1 : 0);
            z.setHealth(health);
            z.getPersistentDataContainer().set(Markers.key(plugin), PersistentDataType.STRING, actorId);
        });
    }

    private static void attribute(Zombie z, Attribute a, double value) {
        AttributeInstance i = z.getAttribute(a);
        if (i == null) throw new IllegalStateException("a Zombie has no attribute " + a.key() + " on this server version");
        i.setBaseValue(value);
    }
}
