package servermultitool.core.blocklog;

/** One result line and the spot it is about (for a blast, its newest block). */
public record ResultLine(String text, Position at) {
    /** The coordinates as the result texts write them, e.g. {@code (120, 64, -30)}. */
    public String coordinates() {
        return "(" + at.x() + ", " + at.y() + ", " + at.z() + ")";
    }

    /** Where {@link #coordinates()} starts in the text (the last match, as every line ends with them); -1 if absent. */
    public int coordinatesIndex() {
        return text.lastIndexOf(coordinates());
    }
}
