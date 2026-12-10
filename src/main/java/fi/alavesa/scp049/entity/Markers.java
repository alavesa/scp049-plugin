package fi.alavesa.scp049.entity;

import fi.alavesa.scp049.Scp049Plugin;
import org.bukkit.NamespacedKey;

/** The persistent-data key that marks an entity (a body or a display) as made by this plugin. */
public final class Markers {

    private Markers() { }

    public static NamespacedKey key(Scp049Plugin plugin) { return new NamespacedKey(plugin, "actor"); }
}
