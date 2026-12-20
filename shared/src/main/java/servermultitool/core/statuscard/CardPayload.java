package servermultitool.core.statuscard;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import servermultitool.core.alert.DiscordPayload;

/**
 * Turns a filled look into the JSON Discord takes, cut to its limits. Parts that are gone are sent as empty, so editing
 * the message removes them. Nothing in it can ping anyone.
 */
public final class CardPayload {
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final int MESSAGE_MAX = 2000;
    private static final int TITLE_MAX = 256;
    private static final int LINES_MAX = 4096;
    private static final int BOXES_MAX = CardSettingsParser.MAX_BOXES;
    private static final int BOX_NAME_MAX = 256;
    private static final int BOX_VALUE_MAX = 1024;
    private static final int FOOTER_MAX = 2048;
    /** For title, lines, boxes and footer together. */
    private static final int CARD_MAX = 6000;
    /** Discord refuses an empty box name; this one shows as empty. */
    private static final String INVISIBLE = "\u200B";

    private CardPayload() {
    }

    /** Empty when the look has nothing to show at all. */
    public static Optional<String> json(CardLook look, Instant now) {
        JsonObject embed = embed(look, now);
        if (embed == null && look.message().isBlank()) {
            return Optional.empty();
        }
        JsonObject mentions = new JsonObject();
        mentions.add("parse", new JsonArray());
        JsonArray embeds = new JsonArray();
        if (embed != null) {
            embeds.add(embed);
        }
        JsonObject root = new JsonObject();
        root.addProperty("content", look.message().isBlank() ? "" : DiscordPayload.truncate(look.message(), MESSAGE_MAX));
        root.add("allowed_mentions", mentions);
        root.add("embeds", embeds);
        return Optional.of(GSON.toJson(root));
    }

    private static JsonObject embed(CardLook look, Instant now) {
        String title = look.title().isBlank() ? "" : DiscordPayload.truncate(look.title(), TITLE_MAX);
        String joined = String.join("\n", look.lines());
        String lines = joined.isBlank() ? "" : DiscordPayload.truncate(joined, LINES_MAX);
        String footer = look.footer().isBlank() ? "" : DiscordPayload.truncate(look.footer(), FOOTER_MAX);
        List<CardBox> boxes = new ArrayList<>();
        int length = title.length() + lines.length() + footer.length();
        for (CardBox b : look.boxes().subList(0, Math.min(BOXES_MAX, look.boxes().size()))) {
            CardBox cut = new CardBox(b.name().isBlank() ? INVISIBLE : DiscordPayload.truncate(b.name(), BOX_NAME_MAX),
                    DiscordPayload.truncate(b.value(), BOX_VALUE_MAX), b.inline());
            length += cut.name().length() + cut.value().length();
            if (length > CARD_MAX) {
                break;
            }
            boxes.add(cut);
        }
        int rest = CARD_MAX - title.length() - footer.length();
        if (lines.length() > rest) {
            lines = DiscordPayload.truncate(lines, rest);
        }
        if (title.isEmpty() && lines.isEmpty() && footer.isEmpty() && boxes.isEmpty() && look.smallPicture().isEmpty()
                && look.bigPicture().isEmpty()) {
            return null;
        }

        JsonObject e = new JsonObject();
        text(e, "title", title);
        if (!title.isEmpty()) {
            text(e, "url", look.titleLink());
        }
        text(e, "description", lines);
        look.color().ifPresent(c -> e.addProperty("color", c));
        if (!boxes.isEmpty()) {
            JsonArray fields = new JsonArray();
            for (CardBox b : boxes) {
                JsonObject f = new JsonObject();
                f.addProperty("name", b.name());
                f.addProperty("value", b.value());
                f.addProperty("inline", b.inline());
                fields.add(f);
            }
            e.add("fields", fields);
        }
        picture(e, "thumbnail", look.smallPicture());
        picture(e, "image", look.bigPicture());
        if (!footer.isEmpty()) {
            JsonObject f = new JsonObject();
            f.addProperty("text", footer);
            text(f, "icon_url", look.footerIcon());
            e.add("footer", f);
        }
        if (look.showTime()) {
            e.addProperty("timestamp", now.toString());
        }
        return e;
    }

    private static void text(JsonObject o, String key, String value) {
        if (!value.isEmpty()) {
            o.addProperty(key, value);
        }
    }

    private static void picture(JsonObject embed, String key, String link) {
        if (!link.isEmpty()) {
            JsonObject p = new JsonObject();
            p.addProperty("url", link);
            embed.add(key, p);
        }
    }
}
