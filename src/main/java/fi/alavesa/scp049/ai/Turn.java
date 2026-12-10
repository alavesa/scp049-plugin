package fi.alavesa.scp049.ai;

/** One message of the conversation: role is "user" (the sensor message) or "model" (the commands). */
public record Turn(String role, String text) { }
