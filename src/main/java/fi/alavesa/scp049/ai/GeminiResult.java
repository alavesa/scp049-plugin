package fi.alavesa.scp049.ai;

/** The outcome of a Gemini request: the answer text, or what went wrong. */
public record GeminiResult(boolean ok, String text, String error, long millis) {

    static GeminiResult success(String text, long millis) { return new GeminiResult(true, text, "", millis); }

    static GeminiResult failure(String error, long millis) { return new GeminiResult(false, "", error, millis); }
}
