package servermultitool.core.alert;

/** One event's Discord message settings. A blank part means the built-in part. */
public record DiscordMessage(boolean enabled, String webhook, String ping, String title, String text) {
    public static final DiscordMessage DEFAULT = new DiscordMessage(true, "", "", "", "");
}
