package fi.alavesa.scp049.render;

import fi.alavesa.scp049.Scp049Plugin;
import fi.alavesa.scp049.bbmodel.BbModel;
import fi.alavesa.scp049.bbmodel.BbModel.Bone;
import fi.alavesa.scp049.bbmodel.Pose;
import fi.alavesa.scp049.bbmodel.Skeleton;
import fi.alavesa.scp049.config.Settings;
import fi.alavesa.scp049.entity.Markers;
import fi.alavesa.scp049.pack.ItemModelWriter;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.joml.Matrix4d;
import org.joml.Matrix4f;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.List;

/**
 * A model in the world: one {@code item_display} per bone (a second, full-bright one for the bone's emissive faces),
 * posed from {@link Pose}s. The displays are spawned whether or not any client has the resource pack.
 * <p>
 * Synchronisation with the body: the displays are not passengers (a passenger is only ticked on the client while
 * its vehicle is). They are teleported to the body whenever it moved, with a teleport duration equal to the update
 * interval, and every bone's transformation is interpolated over the same interval, so a 10 Hz update looks smooth.
 * The body's yaw and the model scale are part of the transformation; the displays themselves never rotate.
 * Only bones whose matrix changed since the last update are sent.
 * <p>
 * Server thread only.
 */
public final class ModelRig {

    private static final class Part {
        final Bone bone;
        final boolean emissive;
        final ItemDisplay display;
        final float[] last = new float[16];
        boolean sent;

        Part(Bone bone, boolean emissive, ItemDisplay display) { this.bone = bone; this.emissive = emissive; this.display = display; }
    }

    private final Scp049Plugin plugin;
    private final BbModel model;
    private final Settings settings;
    private final List<Part> parts = new ArrayList<>();
    private Matrix4d[] chains;
    private final Matrix4d base = new Matrix4d();
    private Location lastLocation;
    private float lastYaw = Float.NaN;

    public ModelRig(Scp049Plugin plugin, BbModel model, Settings settings) {
        this.plugin = plugin;
        this.model = model;
        this.settings = settings;
    }

    public BbModel model() { return model; }

    /** Spawns the displays at {@code at}. Each failure is thrown, not skipped. */
    public void spawn(Location at) {
        float size = (float) (Math.max(model.boundsMax[0] - model.boundsMin[0], Math.max(model.boundsMax[1], model.boundsMax[2] - model.boundsMin[2])) / 16.0 * settings.modelScale * 2 + 2);
        for (Bone bone : model.bones) {
            for (boolean emissive : new boolean[] {false, true}) {
                if (!ItemModelWriter.hasFaces(model, bone, emissive)) continue;
                NamespacedKey key = NamespacedKey.fromString(ItemModelWriter.itemId(model, bone, emissive));
                if (key == null) throw new IllegalStateException("bad item model id " + ItemModelWriter.itemId(model, bone, emissive));
                ItemStack stack = new ItemStack(Material.PAPER);
                ItemMeta meta = stack.getItemMeta();
                meta.setItemModel(key);
                stack.setItemMeta(meta);
                ItemDisplay display = at.getWorld().spawn(at, ItemDisplay.class, d -> {
                    d.setPersistent(false);
                    d.setInvulnerable(true);
                    d.setGravity(false);
                    d.setItemStack(stack);
                    d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
                    d.setInterpolationDuration(settings.updateInterval);
                    d.setInterpolationDelay(0);
                    d.setTeleportDuration(settings.updateInterval);
                    d.setViewRange((float) settings.viewRange);
                    d.setDisplayWidth(size);
                    d.setDisplayHeight(size);
                    if (emissive) d.setBrightness(new Display.Brightness(15, 15));
                    d.getPersistentDataContainer().set(Markers.key(plugin), PersistentDataType.STRING, "display");
                });
                parts.add(new Part(bone, emissive, display));
            }
        }
        lastLocation = at.clone();
    }

    public boolean spawned() { return !parts.isEmpty(); }

    /**
     * Moves and poses the model.
     *
     * @param feet where the body stands
     * @param yaw  the body's yaw in Minecraft degrees
     */
    public void update(Location feet, float yaw, Pose[] poses) {
        if (parts.isEmpty()) return;
        chains = Skeleton.chains(model, poses);
        // Blockbench models face north (-Z); Minecraft yaw 0 faces south (+Z)
        double facing = settings.modelFacingSouth ? -Math.toRadians(yaw) : Math.PI - Math.toRadians(yaw);
        base.identity().rotateY(facing).scale(settings.modelScale);
        boolean moved = lastLocation == null || lastLocation.getWorld() != feet.getWorld() || lastLocation.distanceSquared(feet) > 1e-6;
        Matrix4d m = new Matrix4d();
        Matrix4f f = new Matrix4f();
        float[] values = new float[16];
        for (Part part : parts) {
            ItemDisplay d = part.display;
            if (!d.isValid()) continue;
            m.set(base).mul(Skeleton.display(part.bone, chains[part.bone.index]));
            f.set(m).get(values);
            boolean changed = !part.sent;
            for (int i = 0; i < 16 && !changed; i++) changed = Math.abs(values[i] - part.last[i]) > 1e-4f;
            if (moved) d.teleport(feet);
            if (changed) {
                d.setInterpolationDelay(0);
                d.setTransformationMatrix(f);
                System.arraycopy(values, 0, part.last, 0, 16);
                part.sent = true;
            }
        }
        if (moved) lastLocation = feet.clone();
        lastYaw = yaw;
    }

    /** Where a locator is, relative to the body's feet and including the body's yaw and the model scale; null without that locator or before the first update. */
    public Vector3d locatorOffset(String name) {
        BbModel.Locator l = model.locator(name);
        if (l == null || chains == null) return null;
        return base.transformPosition(Skeleton.locator(l, chains));
    }

    public void remove() {
        for (Part p : parts) if (p.display.isValid()) p.display.remove();
        parts.clear();
    }

    /** True when every display entity still exists. */
    public boolean intact() {
        for (Part p : parts) if (!p.display.isValid()) return false;
        return true;
    }
}
