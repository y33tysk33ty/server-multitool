package servermultitool.core.config;

/** A config file could not be parsed. The message is only the line number, never any file text (it may hold secrets). */
public final class JsoncException extends Exception {
    private final int line;

    public JsoncException(int line) {
        super("line " + line);
        this.line = line;
    }

    public int line() {
        return line;
    }
}
