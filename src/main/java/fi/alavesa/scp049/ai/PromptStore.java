package fi.alavesa.scp049.ai;

import fi.alavesa.scp049.Scp049Plugin;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** prompt.txt: the system prompt. A complete default ships in the jar and is written on the first start. */
public final class PromptStore {

    private final Scp049Plugin plugin;
    private volatile String prompt = "";

    public PromptStore(Scp049Plugin plugin) { this.plugin = plugin; }

    public String prompt() { return prompt; }

    /** Reads (and, when missing, first writes) prompt.txt. Blocking: call it off the server thread. */
    public void load() throws IOException {
        Path file = plugin.getDataFolder().toPath().resolve("prompt.txt");
        if (!Files.exists(file)) {
            try (InputStream in = plugin.getResource("prompt.txt")) {
                if (in == null) throw new IOException("the plugin jar has no prompt.txt");
                Files.createDirectories(file.getParent());
                Files.write(file, in.readAllBytes());
            }
        }
        String text = Files.readString(file, StandardCharsets.UTF_8).strip();
        if (text.isEmpty()) throw new IOException(file + " is empty");
        prompt = text;
    }
}
