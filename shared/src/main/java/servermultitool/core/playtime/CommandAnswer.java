package servermultitool.core.playtime;

/**
 * What a command the server ran for Playtime came to. Since Minecraft 1.20.3 a command reports its result to a
 * callback, and some report nothing: {@code /function} without a {@code return} line, or a command that could not be
 * read at all. The second kind sends an error line, the first does not.
 */
public final class CommandAnswer {
    private Integer result;
    private boolean error;

    public void result(boolean success, int value) {
        result = success ? value : 0;
    }

    public void errorLine() {
        error = true;
    }

    /** 0 when the command failed. */
    public int value() {
        return result != null ? result : error ? 0 : 1;
    }
}
