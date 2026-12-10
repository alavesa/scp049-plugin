package fi.alavesa.scp049.entity;

import fi.alavesa.scp049.Scp049Plugin;
import fi.alavesa.scp049.bbmodel.BbModel;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.model.user.User;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Owns SCP-049 (at most one) and the zombies, ticks them, keeps their chunks loaded and cleans up after them.
 * Server thread only.
 */
public final class ActorManager {

    /** A chunk ticket this manager holds. */
    private record Held(UUID world, int x, int z) { }

    private final Scp049Plugin plugin;
    private Scp049 scp;
    private final List<ZombieActor> zombies = new ArrayList<>();
    private final Set<UUID> pendingCures = new HashSet<>();
    /** Which model role each zombie has (zombie id -> role), for a model reload. */
    private final java.util.Map<String, String> roles = new java.util.HashMap<>();
    private final Set<Held> held = new HashSet<>();
    private BukkitTask task;
    private long ticks;

    public ActorManager(Scp049Plugin plugin) { this.plugin = plugin; }

    public void start() {
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
    }

    /** Removes every entity and releases every chunk. */
    public void shutdown() {
        if (task != null) task.cancel();
        task = null;
        despawnScp();
        clearZombies();
        sweepOrphans();
        releaseChunks(Set.of());
    }

    // ------------------------------------------------------------------ SCP-049

    public Scp049 scp() { return scp; }

    /** @throws IllegalStateException when SCP-049 already exists */
    public Scp049 spawnScp(Location at) {
        if (scp != null) throw new IllegalStateException("SCP-049 already exists (at " + scp.location().toVector() + "); /049 despawn it first");
        hold(at);
        scp = new Scp049(plugin, at, plugin.model("scp049"));
        return scp;
    }

    public boolean despawnScp() {
        if (scp == null) return false;
        scp.remove();
        scp = null;
        return true;
    }

    // ------------------------------------------------------------------ zombies

    public int zombieCount() { return zombies.size(); }

    /** Spawns a zombie at {@code at} (same yaw) with the model that belongs to {@code role}. */
    public ZombieActor spawnZombie(Location at, String role) {
        hold(at);
        ZombieActor z = new ZombieActor(plugin, at, plugin.model(role));
        zombies.add(z);
        roles.put(z.id(), role);
        while (zombies.size() > plugin.settings().zombieMax) zombies.remove(0).remove();
        return z;
    }

    public int clearZombies() {
        int n = zombies.size();
        for (ZombieActor z : zombies) z.remove();
        zombies.clear();
        return n;
    }

    /** The model role for a player: security, scientist, or classd for every other primary LuckPerms group. */
    public String roleFor(Player player) {
        String group;
        try {
            User user = LuckPermsProvider.get().getUserManager().getUser(player.getUniqueId());
            if (user == null) throw new IllegalStateException("LuckPerms has no loaded user for " + player.getName());
            group = user.getPrimaryGroup();
        } catch (RuntimeException e) {
            plugin.getLogger().severe("Cannot read the primary LuckPerms group of " + player.getName() + " (" + e + "); the zombie gets the classd model.");
            return "classd";
        }
        return switch (group.toLowerCase(Locale.ROOT)) {
            case "security" -> "security";
            case "scientist" -> "scientist";
            default -> "classd";
        };
    }

    // ------------------------------------------------------------------ cures

    /** SCP-049 is about to kill this player: the death handler gives them the message and a zombie. */
    void beginCure(Player p) { pendingCures.add(p.getUniqueId()); }

    boolean endCure(Player p) { return pendingCures.remove(p.getUniqueId()); }

    // ------------------------------------------------------------------ lookup

    /** The actor a body entity belongs to, or null for any other entity. */
    public Actor actorOf(Entity e) {
        if (e == null) return null;
        String id = e.getPersistentDataContainer().get(Markers.key(plugin), PersistentDataType.STRING);
        if (id == null) return null;
        if (scp != null && scp.id().equals(id)) return scp;
        for (ZombieActor z : zombies) if (z.id().equals(id)) return z;
        return null;
    }

    /** True for an entity this plugin made (also one left over from a crash, which has no actor any more). */
    public boolean isOurs(Entity e) {
        return e.getPersistentDataContainer().has(Markers.key(plugin), PersistentDataType.STRING);
    }

    void zombieDied(ZombieActor z) {
        zombies.remove(z);
        roles.remove(z.id());
        z.remove();
    }

    /** A world is being unloaded: nothing of ours may stay in it. */
    void worldUnloading(World w) {
        if (scp != null && scp.location().getWorld() == w) {
            plugin.getLogger().warning("The world '" + w.getName() + "' is being unloaded: SCP-049 was despawned.");
            despawnScp();
        }
        for (Iterator<ZombieActor> it = zombies.iterator(); it.hasNext(); ) {
            ZombieActor z = it.next();
            if (z.location().getWorld() == w) { z.remove(); it.remove(); }
        }
        held.removeIf(h -> h.world().equals(w.getUID()));
    }

    /** Re-creates the displays of every actor from the (re)loaded models. */
    public void refreshModels() {
        if (scp != null) scp.setModel(plugin.model("scp049"));
        for (ZombieActor z : zombies) z.setModel(plugin.model(roleOf(z)));
    }


    private String roleOf(ZombieActor z) { return roles.getOrDefault(z.id(), "classd"); }

    // ------------------------------------------------------------------ tick

    private void tick() {
        ticks++;
        if (scp != null) {
            if (scp.lost()) reviveScp();
            else scp.tick();
        }
        for (Iterator<ZombieActor> it = zombies.iterator(); it.hasNext(); ) {
            ZombieActor z = it.next();
            if (z.lost()) {
                z.remove();
                roles.remove(z.id());
                it.remove();
                continue;
            }
            z.tick();
        }
        if (ticks % 20 == 0) keepChunksLoaded();
    }

    /** SCP-049 cannot be removed for good: when its body is gone (killed or removed by something else) a new one stands where it was. */
    private void reviveScp() {
        Location at = scp.lastKnown();
        World world = at.getWorld();
        if (world == null || Bukkit.getWorld(world.getUID()) == null) {
            plugin.getLogger().severe("SCP-049's body was lost and its world is no longer loaded; it was despawned.");
            despawnScp();
            return;
        }
        plugin.getLogger().warning("SCP-049's body was removed or killed by something else (at " + at.toVector() + "); it is back where it was.");
        Scp049 old = scp;
        old.remove();
        hold(at);
        scp = new Scp049(plugin, at, plugin.model("scp049"), old);
    }

    /** Takes the chunk tickets around {@code at} before something is spawned there, so the body is born into a loaded, ticking chunk. */
    private void hold(Location at) {
        int radius = plugin.settings().keepLoadedRadius, cx = at.getBlockX() >> 4, cz = at.getBlockZ() >> 4;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                Held h = new Held(at.getWorld().getUID(), cx + dx, cz + dz);
                if (held.add(h)) at.getWorld().addPluginChunkTicket(h.x(), h.z(), plugin);
            }
        }
    }

    private void keepChunksLoaded() {
        int radius = plugin.settings().keepLoadedRadius;
        Set<Held> wanted = new HashSet<>();
        List<Actor> all = new ArrayList<>(zombies);
        if (scp != null) all.add(scp);
        for (Actor a : all) {
            Location l = a.location();
            int cx = l.getBlockX() >> 4, cz = l.getBlockZ() >> 4;
            for (int dx = -radius; dx <= radius; dx++)
                for (int dz = -radius; dz <= radius; dz++) wanted.add(new Held(l.getWorld().getUID(), cx + dx, cz + dz));
        }
        for (Held h : wanted) {
            if (held.contains(h)) continue;
            World w = Bukkit.getWorld(h.world());
            if (w != null) w.addPluginChunkTicket(h.x(), h.z(), plugin);
        }
        releaseChunks(wanted);
        held.clear();
        held.addAll(wanted);
    }

    private void releaseChunks(Set<Held> keep) {
        for (Held h : held) {
            if (keep.contains(h)) continue;
            World w = Bukkit.getWorld(h.world());
            if (w != null) w.removePluginChunkTicket(h.x(), h.z(), plugin);
        }
        if (keep.isEmpty()) held.clear();
    }

    /** Removes bodies and displays of ours that no actor owns (left behind by a crash). */
    private void sweepOrphans() {
        for (World w : Bukkit.getWorlds()) {
            for (Entity e : w.getEntities()) {
                if (isOurs(e)) e.remove();
            }
        }
    }

    /** Called at startup: leftovers of a crashed run are removed (nothing persists across restarts). */
    public void removeLeftovers() { sweepOrphans(); }
}
