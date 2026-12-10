package fi.alavesa.scp049.config;

import org.bukkit.configuration.file.FileConfiguration;

import java.util.Locale;

/**
 * An immutable, validated snapshot of config.yml. A missing or out-of-range value is an error with the option's
 * name in it - nothing is replaced by another value.
 */
public final class Settings {

    public static final String NAMESPACE = "scp049";

    /** Thrown by {@link #read} for an invalid config.yml. */
    public static final class ConfigException extends RuntimeException {
        public ConfigException(String message) { super(message); }
    }

    // gemini
    public final String apiKey, model, endpoint, thinkingLevel;
    public final double temperature;
    public final int maxOutputTokens, timeoutSeconds, maxRetries, retryBaseDelayMs;
    // ai
    public final int historyTurns, maxCommands, maxSayLength, maxQueueWaitSeconds, minStepDelayMs;
    public final double aiMaxSpeed;
    public final boolean sensorDetails;
    // sight
    public final double sightRange, sightFov;
    public final boolean darknessPenalty;
    // movement
    public final double maxBlocksPerSecond, turnRate, stepHeight, jumpVelocity, stuckSeconds;
    public final int keepLoadedRadius;
    public final boolean autoOpenDoors;
    // attack
    public final double attackRange, attackCooldown, freezeSeconds, graceSeconds, spawnProtectionRadius;
    public final String deathMessage;
    // models
    public final String modelScp049, modelClassd, modelSecurity, modelScientist, signMode;
    public final double modelScale, hitboxWidth, hitboxHeight;
    /** true: the model's front is its south side (+Z); false: north (-Z), which is Blockbench's own front. */
    public final boolean modelFacingSouth;
    // render / animation
    public final int updateInterval, crossfadeTicks;
    public final double viewRange, walkReferenceSpeed;
    // zombies
    public final double zombieHealth, zombieSpeed, zombieSight, zombieAttackRange, zombieCooldown, zombieDamage;
    public final int zombieMax;
    // captions
    public final boolean captionsEnabled;
    public final double captionRange, charsPerTick, holdTicksPerChar, captionScale, captionBottom, captionBgAlpha;
    public final int holdBaseTicks, holdMaxTicks, captionColor;
    // chat
    public final boolean chatEnabled;
    public final double chatRange;
    // tts
    public final boolean ttsEnabled;
    public final float ttsVolume, ttsPitch, ttsPitchVariation, ttsGlitch;
    // sounds
    public final double soundCooldown, soundRange;
    public final float soundVolume, soundPitch;
    // resource pack
    public final int httpPort, formatMin, formatMax;
    public final String bindAddress, publicHost, packPrompt, packDescription;
    // debug
    public final boolean debug;

    private final FileConfiguration c;

    private Settings(FileConfiguration c) {
        this.c = c;
        apiKey = str("gemini.api-key", true);
        model = str("gemini.model", false);
        endpoint = str("gemini.endpoint", false).replaceAll("/+$", "");
        thinkingLevel = str("gemini.thinking-level", true);
        temperature = dbl("gemini.temperature", 0, 2);
        maxOutputTokens = integer("gemini.max-output-tokens", 16, 8192);
        timeoutSeconds = integer("gemini.timeout-seconds", 1, 120);
        maxRetries = integer("gemini.max-retries", 0, 10);
        retryBaseDelayMs = integer("gemini.retry-base-delay-ms", 50, 30_000);

        historyTurns = integer("ai.history-turns", 1, 200);
        maxCommands = integer("ai.max-commands-per-response", 1, 50);
        maxSayLength = integer("ai.max-say-length", 10, 1000);
        maxQueueWaitSeconds = integer("ai.max-queue-wait-seconds", 1, 120);
        minStepDelayMs = integer("ai.min-step-delay-ms", 0, 60_000);
        aiMaxSpeed = dbl("ai.max-speed", 0.1, 1.0);
        sensorDetails = bool("sensor.include-details");

        sightRange = dbl("sight.range", 1, 128);
        sightFov = dbl("sight.fov", 10, 360);
        darknessPenalty = bool("sight.darkness-penalty");

        maxBlocksPerSecond = dbl("movement.max-blocks-per-second", 0.5, 20);
        turnRate = dbl("movement.turn-rate", 10, 1440);
        stepHeight = dbl("movement.step-height", 0.1, 1.0);
        jumpVelocity = dbl("movement.jump-velocity", 0.2, 0.8);
        stuckSeconds = dbl("movement.stuck-seconds", 0.1, 10);
        keepLoadedRadius = integer("movement.keep-loaded-radius", 0, 8);
        autoOpenDoors = bool("doors.auto-open");

        attackRange = dbl("attack.range", 0.5, 8);
        attackCooldown = dbl("attack.cooldown-seconds", 0, 120);
        freezeSeconds = dbl("attack.freeze-seconds", 0, 60);
        graceSeconds = dbl("attack.grace-seconds", 0, 3600);
        spawnProtectionRadius = dbl("attack.spawn-protection-radius", 0, 256);
        deathMessage = str("attack.death-message", false);

        modelScp049 = fileName("models.scp049");
        modelClassd = fileName("models.classd");
        modelSecurity = fileName("models.security");
        modelScientist = fileName("models.scientist");
        modelScale = dbl("models.scale", 0.1, 10);
        hitboxWidth = dbl("models.hitbox-width", 0.2, 4);
        hitboxHeight = dbl("models.hitbox-height", 0.2, 6);
        signMode = str("models.animation-sign-mode", false).toLowerCase(Locale.ROOT);
        String front = str("models.front", false).toLowerCase(Locale.ROOT);
        if (!front.equals("north") && !front.equals("south")) throw new ConfigException("models.front must be north or south (is '" + front + "')");
        modelFacingSouth = front.equals("south");
        if (!signMode.equals("auto") && !signMode.equals("4") && !signMode.equals("5"))
            throw new ConfigException("models.animation-sign-mode must be auto, 4 or 5 (is '" + signMode + "')");

        updateInterval = integer("render.update-interval-ticks", 1, 10);
        viewRange = dbl("render.view-range", 0.1, 16);
        crossfadeTicks = integer("render.crossfade-ticks", 0, 40);
        walkReferenceSpeed = dbl("animation.walk-reference-speed", 0.1, 1.0);

        zombieHealth = dbl("zombies.health", 1, 2048);
        zombieSpeed = dbl("zombies.speed", 0.1, 1.0);
        zombieSight = dbl("zombies.sight-range", 1, 128);
        zombieAttackRange = dbl("zombies.attack-range", 0.5, 8);
        zombieCooldown = dbl("zombies.attack-cooldown-seconds", 0.1, 60);
        zombieDamage = dbl("zombies.damage", 0, 1000);
        zombieMax = integer("zombies.max-total", 1, 500);

        captionsEnabled = bool("captions.enabled");
        captionRange = dbl("captions.range", 1, 512);
        charsPerTick = dbl("captions.chars-per-tick", 0.1, 20);
        holdBaseTicks = integer("captions.hold-base-ticks", 0, 6000);
        holdTicksPerChar = dbl("captions.hold-ticks-per-char", 0, 50);
        holdMaxTicks = integer("captions.hold-max-ticks", 1, 12_000);
        captionScale = dbl("captions.scale", 0.25, 8);
        captionBottom = dbl("captions.bottom", 0, 500);
        captionBgAlpha = dbl("captions.background-alpha", 0, 1);
        String color = str("captions.color", false);
        if (!color.matches("#[0-9a-fA-F]{6}")) throw new ConfigException("captions.color must look like #7DFF99 (is '" + color + "')");
        captionColor = Integer.parseInt(color.substring(1), 16);

        chatEnabled = bool("chat.enabled");
        chatRange = dbl("chat.range", 1, 512);

        ttsEnabled = bool("tts.enabled");
        ttsVolume = (float) dbl("tts.volume", 0, 4);
        ttsPitch = (float) dbl("tts.pitch", 0.5, 2);
        ttsPitchVariation = (float) dbl("tts.pitch-variation", 0, 0.3);
        ttsGlitch = (float) dbl("tts.glitch-chance", 0, 1);

        soundCooldown = dbl("sounds.cooldown-seconds", 0, 600);
        soundVolume = (float) dbl("sounds.volume", 0, 4);
        soundPitch = (float) dbl("sounds.pitch", 0.5, 2);
        soundRange = dbl("sounds.range", 1, 512);

        httpPort = integer("resource-pack.http-port", 1, 65535);
        bindAddress = str("resource-pack.bind-address", false);
        publicHost = str("resource-pack.public-host", true);
        packPrompt = str("resource-pack.prompt", true);
        formatMin = integer("resource-pack.format-min", 1, 1000);
        formatMax = integer("resource-pack.format-max", 1, 1000);
        if (formatMax < formatMin) throw new ConfigException("resource-pack.format-max is lower than format-min");
        packDescription = str("resource-pack.description", true);
        debug = bool("debug.enabled");
    }

    /** @throws ConfigException when any option is missing or out of range */
    public static Settings read(FileConfiguration config) {
        return new Settings(config);
    }

    /** The key to use: the environment variable GEMINI_API_KEY when set, else gemini.api-key. */
    public String effectiveApiKey() {
        String env = System.getenv("GEMINI_API_KEY");
        return env != null && !env.isBlank() ? env.trim() : apiKey.trim();
    }

    /** Scale that gives the base Zombie (1.95 blocks high) the configured hitbox height. */
    public double bodyScale() { return hitboxHeight / 1.95; }

    /** {@code seconds} as ticks, at least 1. */
    public static int ticks(double seconds) { return Math.max(1, (int) Math.round(seconds * 20)); }

    // ------------------------------------------------------------------ typed reads

    private void require(String path) {
        if (!c.isSet(path)) throw new ConfigException("config.yml: '" + path + "' is missing");
    }

    private String str(String path, boolean mayBeEmpty) {
        require(path);
        String v = c.getString(path);
        if (v == null || (!mayBeEmpty && v.isBlank())) throw new ConfigException("config.yml: '" + path + "' must not be empty");
        return v;
    }

    private String fileName(String path) {
        String v = str(path, false);
        if (v.contains("/") || v.contains("\\") || v.contains("..")) throw new ConfigException("config.yml: '" + path + "' must be a plain file name (is '" + v + "')");
        return v.replaceAll("(?i)\\.bbmodel$", "");
    }

    private boolean bool(String path) {
        require(path);
        if (!c.isBoolean(path)) throw new ConfigException("config.yml: '" + path + "' must be true or false");
        return c.getBoolean(path);
    }

    private double dbl(String path, double min, double max) {
        require(path);
        if (!(c.isDouble(path) || c.isInt(path))) throw new ConfigException("config.yml: '" + path + "' must be a number");
        double v = c.getDouble(path);
        if (Double.isNaN(v) || v < min || v > max) throw new ConfigException("config.yml: '" + path + "' must be between " + min + " and " + max + " (is " + v + ")");
        return v;
    }

    private int integer(String path, int min, int max) {
        require(path);
        if (!c.isInt(path)) throw new ConfigException("config.yml: '" + path + "' must be a whole number");
        int v = c.getInt(path);
        if (v < min || v > max) throw new ConfigException("config.yml: '" + path + "' must be between " + min + " and " + max + " (is " + v + ")");
        return v;
    }
}
