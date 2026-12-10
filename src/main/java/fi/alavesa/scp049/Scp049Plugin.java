package fi.alavesa.scp049;

import fi.alavesa.scp049.ai.AiLoop;
import fi.alavesa.scp049.ai.GeminiClient;
import fi.alavesa.scp049.ai.PromptStore;
import fi.alavesa.scp049.bbmodel.BbModel;
import fi.alavesa.scp049.caption.CaptionPrefs;
import fi.alavesa.scp049.caption.CaptionService;
import fi.alavesa.scp049.command.Scp049Command;
import fi.alavesa.scp049.config.Settings;
import fi.alavesa.scp049.entity.ActorListener;
import fi.alavesa.scp049.entity.ActorManager;
import fi.alavesa.scp049.pack.PackService;
import fi.alavesa.scp049.sound.SoundPlayer;
import fi.alavesa.scp049.sound.Speech;
import fi.alavesa.scp049.voice.Pronouncer;
import fi.alavesa.scp049.voice.Voice;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.concurrent.CompletableFuture;

/**
 * SCP-049, the Plague Doctor: a Gemini-driven hunter (see {@link AiLoop}) with a Blockbench model drawn by display
 * entities ({@link fi.alavesa.scp049.render.ModelRig}) from a generated resource pack ({@link PackService}), captions and
 * a synthesised voice shared in design with SCP-079, and zombies ({@link fi.alavesa.scp049.entity.ZombieActor}) where it
 * cures somebody.
 */
public final class Scp049Plugin extends JavaPlugin {

    private volatile Settings settings;
    private ActorManager actors;
    private PackService packs;
    private PromptStore prompts;
    private GeminiClient gemini;
    private AiLoop ai;
    private CaptionService captions;
    private CaptionPrefs captionPrefs;
    private Speech speech;
    private SoundPlayer sounds;
    private final Voice voice = new Voice();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        try {
            settings = Settings.read(getConfig());
        } catch (Settings.ConfigException e) {
            getLogger().severe(e.getMessage());
            getLogger().severe("SCP049 is disabled until config.yml is fixed.");
            Bukkit.getPluginManager().disablePlugin(this);
            return;
        }
        for (String dir : new String[] {"models", "sounds", "generated"}) {
            try {
                Files.createDirectories(getDataFolder().toPath().resolve(dir));
            } catch (IOException e) {
                getLogger().severe("Cannot create " + dir + "/: " + e);
            }
        }

        actors = new ActorManager(this);
        packs = new PackService(this);
        prompts = new PromptStore(this);
        gemini = new GeminiClient(() -> settings);
        ai = new AiLoop(this, gemini);
        captions = new CaptionService(this);
        captionPrefs = new CaptionPrefs(this);
        captionPrefs.load();
        speech = new Speech(this);
        sounds = new SoundPlayer(this);

        Bukkit.getPluginManager().registerEvents(new ActorListener(this), this);
        PluginCommand command = getCommand("049");
        if (command == null) throw new IllegalStateException("plugin.yml has no command 049");
        Scp049Command handler = new Scp049Command(this);
        command.setExecutor(handler);
        command.setTabCompleter(handler);

        actors.removeLeftovers();
        actors.start();

        try {
            packs.start(settings);
        } catch (IOException e) {
            getLogger().severe("Cannot start the resource pack server on " + settings.bindAddress + ":" + settings.httpPort + ": " + e.getMessage()
                + " - change resource-pack.http-port / bind-address. Players cannot download the pack until then.");
        }
        loadPrompt();
        loadVoice();
        rebuildPack(null, false);
    }

    @Override
    public void onDisable() {
        if (ai != null) ai.stop();
        if (captions != null) captions.clearAll();
        if (actors != null) actors.shutdown();
        if (packs != null) packs.stop();
        if (gemini != null) gemini.close();
    }

    // ------------------------------------------------------------------ parts

    public Settings settings() { return settings; }

    public ActorManager actors() { return actors; }

    public PackService packs() { return packs; }

    public PromptStore prompts() { return prompts; }

    public AiLoop ai() { return ai; }

    public CaptionService captions() { return captions; }

    public CaptionPrefs captionPrefs() { return captionPrefs; }

    public Speech speech() { return speech; }

    public SoundPlayer sounds() { return sounds; }

    public Voice voice() { return voice; }

    /** The plugin's own jar (the pack files are read from it). */
    public File jarFile() { return getFile(); }

    /** The parsed model for a role (scp049, classd, security, scientist), or null when it failed to load. */
    public BbModel model(String role) {
        PackService.Snapshot s = packs.snapshot();
        return s == null ? null : s.models().get(role);
    }

    // ------------------------------------------------------------------ (re)loading

    private void loadPrompt() {
        Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
            try {
                prompts.load();
            } catch (IOException e) {
                getLogger().severe("Cannot read prompt.txt: " + e.getMessage());
            }
        });
    }

    private void loadVoice() {
        Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
            try {
                voice.install(Pronouncer.load());
            } catch (IOException e) {
                getLogger().severe("Text-to-speech cannot start, the pronunciation dictionary failed to load: " + e.getMessage());
            }
        });
    }

    /**
     * Re-reads the models and sounds, rebuilds the pack when an input changed and serves it.
     *
     * @param sender   told how it went; may be null (startup)
     * @param resend   send the pack to everybody online afterwards (also when nothing changed)
     */
    public CompletableFuture<PackService.Snapshot> rebuildPack(CommandSender sender, boolean resend) {
        return packs.rebuild(settings).whenComplete((snap, error) -> Bukkit.getScheduler().runTask(this, () -> {
            if (error != null) {
                Throwable cause = error.getCause() != null ? error.getCause() : error;
                getLogger().severe("The resource pack could not be built: " + cause.getMessage());
                if (sender != null) sender.sendMessage("The resource pack could not be built: " + cause.getMessage());
                return;
            }
            getLogger().info("Resource pack " + (snap.rebuilt() ? "built" : "unchanged") + ": sha1 " + snap.sha1() + ", " + snap.models().size() + " model(s) loaded, URL " + packs.url());
            actors.refreshModels();
            if (resend || snap.rebuilt()) packs.sendToAll();
            if (sender != null) sender.sendMessage("Resource pack " + (snap.rebuilt() ? "rebuilt" : "unchanged") + " (" + snap.models().size() + " model(s), sha1 " + snap.sha1().substring(0, 8) + ").");
        }));
    }

    /** /049 reload: config.yml, prompt.txt, models and sounds. A config.yml with an error changes nothing. */
    public void reloadAll(CommandSender sender) {
        reloadConfig();
        try {
            settings = Settings.read(getConfig());
        } catch (Settings.ConfigException e) {
            sender.sendMessage("config.yml is invalid, nothing was reloaded: " + e.getMessage());
            getLogger().severe(e.getMessage());
            return;
        }
        loadPrompt();
        rebuildPack(sender, false);
        sender.sendMessage("Reloaded config.yml and prompt.txt; rebuilding the models and the resource pack...");
    }
}
