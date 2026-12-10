package fi.alavesa.scp049.bbmodel;

/** A .bbmodel that cannot be read; the message says why and is shown in the console as is. */
public final class ModelException extends Exception {

    public ModelException(String message) { super(message); }
}
