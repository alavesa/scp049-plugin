package fi.alavesa.scp049.entity;

import fi.alavesa.scp049.Scp049Plugin;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityCombustEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.entity.EntityTransformEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.event.world.WorldUnloadEvent;

/**
 * Keeps SCP-049 unkillable and the zombies ordinary: cancels every damage source against SCP-049, gives zombies no
 * drops, stops other mobs from targeting or converting our bodies, and turns a cured player into a zombie.
 */
public final class ActorListener implements Listener {

    private final Scp049Plugin plugin;

    public ActorListener(Scp049Plugin plugin) { this.plugin = plugin; }

    private Actor actor(Entity e) { return plugin.actors().actorOf(e); }

    /** Everything that would hurt SCP-049 - players, mobs, fire, explosions, fall, drowning, void, /kill, other plugins - is cancelled. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onDamage(EntityDamageEvent event) {
        if (actor(event.getEntity()) instanceof Scp049) {
            event.setCancelled(true);
            event.setDamage(0);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent event) {
        if (actor(event.getEntity()) instanceof ZombieActor z) z.movement().knockback();
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onCombust(EntityCombustEvent event) {
        if (actor(event.getEntity()) instanceof Scp049) event.setCancelled(true);
    }

    /** A death cannot be cancelled: SCP-049's is undone by the manager next tick, a zombie's cleans up after it. */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDeath(EntityDeathEvent event) {
        Actor a = actor(event.getEntity());
        if (a == null) return;
        event.getDrops().clear();
        event.setDroppedExp(0);
        if (a instanceof ZombieActor z) plugin.actors().zombieDied(z);
        else plugin.getLogger().severe("SCP-049's body died (" + (event.getEntity().getLastDamageCause() == null ? "no cause" : event.getEntity().getLastDamageCause().getCause())
            + "). Something killed it without a cancellable damage event; it is brought back next tick.");
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onTarget(EntityTargetEvent event) {
        if (event.getTarget() != null && plugin.actors().isOurs(event.getTarget())) event.setCancelled(true);
        if (plugin.actors().isOurs(event.getEntity())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onTransform(EntityTransformEvent event) {
        if (plugin.actors().isOurs(event.getEntity())) event.setCancelled(true);
    }

    /** SCP-049 killed this player: give them the death message and a zombie in their place. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onPlayerDeath(PlayerDeathEvent event) {
        Player p = event.getEntity();
        if (!plugin.actors().endCure(p)) return;
        event.deathMessage(Component.text(plugin.settings().deathMessage.replace("<player>", p.getName())));
        Location at = p.getLocation();
        String role = plugin.actors().roleFor(p);
        plugin.actors().spawnZombie(at, role);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        plugin.packs().send(event.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        plugin.captions().clear(event.getPlayer());
    }

    /** Nothing of ours survives a restart: a body saved by a crashed run is removed when its chunk loads. */
    @EventHandler
    public void onEntitiesLoad(EntitiesLoadEvent event) {
        for (Entity e : event.getEntities()) {
            if (plugin.actors().isOurs(e) && plugin.actors().actorOf(e) == null) e.remove();
        }
    }

    @EventHandler
    public void onWorldUnload(WorldUnloadEvent event) {
        plugin.actors().worldUnloading(event.getWorld());
    }
}
