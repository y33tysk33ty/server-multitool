package servermultitool.core.alert;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import servermultitool.core.text.Texts;

/** Builds the Discord webhook JSON for one alert. Never adds command text. */
public final class DiscordPayload {
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final int TITLE_MAX = 256;
    private static final int DESCRIPTION_MAX = 4096;
    private static final int FIELD_VALUE_MAX = 1024;
    private static final int FOOTER_MAX = 2048;

    private DiscordPayload() {
    }

    /** The built-in message (same output as 0.0.3). */
    public static String build(Alert alert, Texts texts) {
        return build(alert, DiscordTemplate.render(alert, DiscordMessage.DEFAULT, "", texts), texts);
    }

    public static String build(Alert alert, DiscordTemplate.Rendered r, Texts texts) {
        JsonObject embed = new JsonObject();
        embed.addProperty("title", truncate(r.title(), TITLE_MAX));
        embed.addProperty("description", truncate(r.description(), DESCRIPTION_MAX));
        embed.addProperty("color", colour(alert.severity()));

        JsonArray fields = new JsonArray();
        alert.location().ifPresent(loc -> {
            JsonObject f = new JsonObject();
            f.addProperty("name", "Location");
            f.addProperty("value", truncate(loc.describe(), FIELD_VALUE_MAX));
            f.addProperty("inline", true);
            fields.add(f);
        });
        embed.add("fields", fields);

        String footerText = alert.reportFile()
                .map(file -> texts.get("alert.report", file))
                .orElse("Server MultiTool · " + alert.moduleId());
        JsonObject footer = new JsonObject();
        footer.addProperty("text", truncate(footerText, FOOTER_MAX));
        embed.add("footer", footer);

        JsonObject mentions = new JsonObject();
        JsonArray parse = new JsonArray();
        if (r.everyone()) {
            parse.add("everyone");
        }
        mentions.add("parse", parse);
        if (r.everyone() || !r.userIds().isEmpty() || !r.roleIds().isEmpty()) {
            mentions.add("users", strings(r.userIds()));
            mentions.add("roles", strings(r.roleIds()));
        }
        JsonArray embeds = new JsonArray();
        embeds.add(embed);

        JsonObject root = new JsonObject();
        root.addProperty("username", "Server MultiTool");
        if (r.content() != null && !r.content().isBlank()) {
            root.addProperty("content", truncate(r.content(), DiscordTemplate.CONTENT_MAX));
        }
        root.add("allowed_mentions", mentions);
        root.add("embeds", embeds);
        return GSON.toJson(root);
    }

    private static int colour(Severity severity) {
        return switch (severity) {
            case INFO -> 0x3498DB;
            case WARNING -> 0xF1C40F;
            case CRITICAL -> 0xE74C3C;
        };
    }

    private static JsonArray strings(java.util.List<String> values) {
        JsonArray array = new JsonArray();
        values.forEach(array::add);
        return array;
    }

    /** Cuts a text to what Discord takes, with an ellipsis at the end. */
    public static String truncate(String s, int max) {
        if (s.length() <= max) {
            return s;
        }
        int end = max - 1;
        if (end > 0 && Character.isHighSurrogate(s.charAt(end - 1))) {
            end--; // never keep half of an emoji or other character outside the basic range
        }
        return s.substring(0, end) + "…";
    }
}
