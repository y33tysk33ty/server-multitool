package servermultitool.core.playtime;

import java.util.regex.Pattern;

/** The {@code &} colour codes of the settings files. */
public final class ColorCodes {
    private static final Pattern CODE = Pattern.compile("&(?=[0-9a-fk-orA-FK-OR])");

    private ColorCodes() {
    }

    /** {@code &a} becomes {@code \u00a7a}; an {@code &} before anything else (as in "Tom & Jerry") stays. */
    public static String apply(String text) {
        return CODE.matcher(text).replaceAll("\u00a7");
    }
}
