package fi.alavesa.scp049.command;

import fi.alavesa.scp049.Scp049Plugin;
import fi.alavesa.scp049.ai.Command;
import fi.alavesa.scp049.ai.CommandParser;
import fi.alavesa.scp049.bbmodel.BbModel;
import fi.alavesa.scp049.entity.Scp049;
import fi.alavesa.scp049.pack.PackBuilder;
import fi.alavesa.scp049.pack.PackService;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * {@code /049 ...}: the admin commands, and the commands the AI uses (which also work by hand). Everything the AI-style
 * commands do goes through {@link CommandParser}, the same validation the AI's text goes through.
 */
public final class Scp049Command implements TabExecutor {

    private static final List<String> ROOT = List.of("spawn", "despawn", "stop", "reload", "models", "zombies", "captions", "tts", "debug",
        "movement", "speed", "say", "sound");
    private static final List<String> MOVEMENT = List.of("walk_forward", "walk_backwards", "walk_left", "walk_right", "rotate", "jump");

    private final Scp049Plugin plugin;

    public Scp049Command(Scp049Plugin plugin) { this.plugin = plugin; }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull org.bukkit.command.Command command, @NotNull String label, @NotNull String[] args) {
        if (args.length == 0) {
            sender.sendMessage("/049 " + String.join("|", ROOT));
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        boolean aiStyle = List.of("movement", "speed", "say", "sound").contains(sub);
        if (sub.equals("captions") && args.length == 2) {
            if (!(sender instanceof Player)) { sender.sendMessage("Console: /049 captions <on|off> <player>"); return true; }
            if (!sender.hasPermission("scp049.captions")) return denied(sender);
        } else if (aiStyle) {
            if (!sender.hasPermission("scp049.command.movement")) return denied(sender);
        } else if (!sender.hasPermission("scp049.admin")) {
            return denied(sender);
        }
        try {
            switch (sub) {
                case "spawn" -> spawn(sender, args);
                case "despawn" -> despawn(sender);
                case "stop" -> stop(sender);
                case "reload" -> plugin.reloadAll(sender);
                case "models" -> models(sender, args);
                case "zombies" -> zombies(sender, args);
                case "captions" -> captions(sender, args);
                case "tts" -> tts(sender, args);
                case "debug" -> debug(sender);
                case "movement", "speed", "say", "sound" -> manual(sender, args);
                default -> sender.sendMessage("Unknown subcommand '" + args[0] + "'. /049 " + String.join("|", ROOT));
            }
        } catch (IllegalArgumentException | IllegalStateException e) {
            sender.sendMessage(e.getMessage());
        }
        return true;
    }

    private boolean denied(CommandSender sender) {
        sender.sendMessage("You do not have permission to do that.");
        return true;
    }

    // ------------------------------------------------------------------ admin

    private void spawn(CommandSender sender, String[] args) {
        Location at;
        if (args.length >= 4) {
            World world = sender instanceof Player p ? p.getWorld() : Bukkit.getWorlds().get(0);
            at = new Location(world, number(args[1]), number(args[2]), number(args[3]));
            if (sender instanceof Player p) at.setYaw(p.getLocation().getYaw());
        } else if (sender instanceof Player p) {
            at = p.getLocation();
        } else {
            throw new IllegalArgumentException("From the console: /049 spawn <x> <y> <z> (in the main world)");
        }
        plugin.actors().spawnScp(at);
        plugin.ai().start();
        sender.sendMessage("SCP-049 spawned at " + String.format(Locale.ROOT, "%.1f %.1f %.1f", at.getX(), at.getY(), at.getZ()) + (plugin.ai().running() ? " and the AI loop started." : "; the AI loop did not start (see the console)."));
    }

    private void despawn(CommandSender sender) {
        plugin.ai().stop();
        sender.sendMessage(plugin.actors().despawnScp() ? "SCP-049 removed and the AI loop stopped. The zombies stay." : "SCP-049 is not spawned.");
    }

    private void stop(CommandSender sender) {
        Scp049 scp = requireScp();
        scp.execute(new Command.Stop());
        sender.sendMessage("SCP-049's movement queue was cancelled.");
    }

    private void models(CommandSender sender, String[] args) {
        String what = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
        switch (what) {
            case "list" -> {
                PackService.Snapshot snap = plugin.packs().snapshot();
                if (snap == null || snap.models().isEmpty()) { sender.sendMessage("No model is loaded (see the console for the reason)."); return; }
                for (BbModel m : snap.models().values()) {
                    sender.sendMessage(m.id + ": " + m.fileName + " - " + m.bones.size() + " bones, " + m.textures.size() + " textures, animations " + m.animations.keySet()
                        + (m.warnings.isEmpty() ? "" : ", " + m.warnings.size() + " warning(s)"));
                }
                sender.sendMessage("sounds in the pack: " + snap.soundNames() + " (of " + PackBuilder.SOUND_NAMES + ")");
            }
            case "reload" -> {
                sender.sendMessage("Reading the models, rebuilding the pack and resending it...");
                plugin.rebuildPack(sender, true);
            }
            default -> sender.sendMessage("/049 models <list|reload>");
        }
    }

    private void zombies(CommandSender sender, String[] args) {
        String what = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
        switch (what) {
            case "count" -> sender.sendMessage(plugin.actors().zombieCount() + " zombie(s) (limit " + plugin.settings().zombieMax + ").");
            case "clear" -> sender.sendMessage("Removed " + plugin.actors().clearZombies() + " zombie(s).");
            case "spawn" -> {
                // not one of the listed commands: a way to look at the three zombie models without being cured
                String role = args.length > 2 ? args[2].toLowerCase(Locale.ROOT) : "classd";
                if (!List.of("classd", "security", "scientist").contains(role)) throw new IllegalArgumentException("/049 zombies spawn <classd|security|scientist>");
                if (!(sender instanceof Player p)) throw new IllegalArgumentException("Only a player can spawn a zombie at their feet.");
                plugin.actors().spawnZombie(p.getLocation(), role);
                sender.sendMessage("A " + role + " zombie was spawned.");
            }
            default -> sender.sendMessage("/049 zombies <count|clear|spawn>");
        }
    }

    private void captions(CommandSender sender, String[] args) {
        if (args.length < 2 || !(args[1].equalsIgnoreCase("on") || args[1].equalsIgnoreCase("off")))
            throw new IllegalArgumentException("/049 captions <on|off> [player]");
        boolean on = args[1].equalsIgnoreCase("on");
        Player target;
        if (args.length >= 3) {
            if (!sender.hasPermission("scp049.admin")) { denied(sender); return; }
            target = Bukkit.getPlayerExact(args[2]);
            if (target == null) throw new IllegalArgumentException("No player called " + args[2] + " is online.");
        } else if (sender instanceof Player p) {
            target = p;
        } else {
            throw new IllegalArgumentException("Console: /049 captions <on|off> <player>");
        }
        plugin.captionPrefs().set(target.getUniqueId(), on);
        if (!on) plugin.captions().clear(target);
        sender.sendMessage("Captions " + (on ? "on" : "off") + " for " + target.getName() + ".");
    }

    private void tts(CommandSender sender, String[] args) {
        if (args.length < 3 || !args[1].equalsIgnoreCase("test")) throw new IllegalArgumentException("/049 tts test <text>");
        Scp049 scp = requireScp();
        Command.Say say = (Command.Say) CommandParser.parseLine("say " + String.join(" ", Arrays.copyOfRange(args, 2, args.length)), plugin.settings(), 1.0);
        scp.execute(say);
        sender.sendMessage("Test line sent through chat, captions and speech.");
    }

    private void debug(CommandSender sender) {
        Scp049 scp = plugin.actors().scp();
        sender.sendMessage("SCP-049: " + (scp == null ? "not spawned" : scp.alive() ? "alive" : "body lost (being restored)"));
        if (scp != null) {
            Location l = scp.location();
            sender.sendMessage("position " + String.format(Locale.ROOT, "%.1f %.1f %.1f", l.getX(), l.getY(), l.getZ()) + " in " + l.getWorld().getName()
                + ", yaw " + Math.round(scp.movement().yaw()) + ", animation '" + scp.animationName() + "'");
            sender.sendMessage("speed setting " + scp.speed() + ", moving at " + String.format(Locale.ROOT, "%.2f", scp.movement().currentSpeed()) + " of max, queue " + scp.queueSize());
        }
        sender.sendMessage("AI loop: " + (plugin.ai().running() ? "running" : "stopped") + ", last Gemini latency "
            + (plugin.ai().lastLatencyMillis() < 0 ? "-" : plugin.ai().lastLatencyMillis() + " ms"));
        List<String> recent = plugin.ai().recent();
        sender.sendMessage("last AI commands (+ accepted, - rejected):" + (recent.isEmpty() ? " none" : ""));
        for (String r : recent) sender.sendMessage("  " + r);
        sender.sendMessage("zombies: " + plugin.actors().zombieCount() + "/" + plugin.settings().zombieMax + ", pack " + (plugin.packs().snapshot() == null ? "not built" : plugin.packs().snapshot().sha1().substring(0, 8)));
    }

    // ------------------------------------------------------------------ the AI's commands, by hand

    private void manual(CommandSender sender, String[] args) {
        Scp049 scp = requireScp();
        StringBuilder line = new StringBuilder(String.join(" ", args));
        Command c = CommandParser.parseLine(line.toString(), plugin.settings(), 1.0);
        scp.execute(c);
        sender.sendMessage("Done: " + c.text());
    }

    private Scp049 requireScp() {
        Scp049 scp = plugin.actors().scp();
        if (scp == null) throw new IllegalStateException("SCP-049 is not spawned. /049 spawn first.");
        return scp;
    }

    private static double number(String text) {
        try {
            double v = Double.parseDouble(text);
            if (Double.isNaN(v) || Double.isInfinite(v)) throw new NumberFormatException();
            return v;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("'" + text + "' is not a number");
        }
    }

    // ------------------------------------------------------------------ completion

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull org.bukkit.command.Command command, @NotNull String alias, @NotNull String[] args) {
        List<String> out = new ArrayList<>();
        boolean admin = sender.hasPermission("scp049.admin"), ai = sender.hasPermission("scp049.command.movement");
        if (args.length == 1) {
            for (String s : ROOT) {
                boolean aiStyle = List.of("movement", "speed", "say", "sound").contains(s);
                if (s.equals("captions") ? sender.hasPermission("scp049.captions") : aiStyle ? ai : admin) out.add(s);
            }
        } else if (args.length == 2) {
            switch (args[0].toLowerCase(Locale.ROOT)) {
                case "movement" -> { if (ai) out.addAll(MOVEMENT); }
                case "models" -> { if (admin) out.addAll(List.of("list", "reload")); }
                case "zombies" -> { if (admin) out.addAll(List.of("count", "clear", "spawn")); }
                case "captions" -> out.addAll(List.of("on", "off"));
                case "tts" -> { if (admin) out.add("test"); }
                case "sound" -> { if (ai) out.addAll(PackBuilder.SOUND_NAMES); }
                case "speed" -> { if (ai) out.addAll(List.of("0.3", "0.5", "0.7", "0.85")); }
                case "spawn" -> { if (admin && sender instanceof Player p) out.add(String.valueOf(p.getLocation().getBlockX())); }
                default -> { }
            }
        } else if (args.length == 3) {
            switch (args[0].toLowerCase(Locale.ROOT)) {
                case "captions" -> { if (admin) Bukkit.getOnlinePlayers().forEach(p -> out.add(p.getName())); }
                case "zombies" -> { if (admin && args[1].equalsIgnoreCase("spawn")) out.addAll(List.of("classd", "security", "scientist")); }
                case "movement" -> {
                    if (ai && !args[1].equalsIgnoreCase("jump")) out.addAll(args[1].equalsIgnoreCase("rotate") ? List.of("90", "-90", "180", "45") : List.of("1", "2", "4", "8"));
                }
                case "spawn" -> { if (admin && sender instanceof Player p) out.add(String.valueOf(p.getLocation().getBlockY())); }
                default -> { }
            }
        } else if (args.length == 4 && args[0].equalsIgnoreCase("spawn") && admin && sender instanceof Player p) {
            out.add(String.valueOf(p.getLocation().getBlockZ()));
        }
        String prefix = args[args.length - 1].toLowerCase(Locale.ROOT);
        return out.stream().filter(s -> s.toLowerCase(Locale.ROOT).startsWith(prefix)).toList();
    }
}
