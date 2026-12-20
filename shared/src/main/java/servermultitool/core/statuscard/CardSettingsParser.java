package servermultitool.core.statuscard;

import java.net.URI;
import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import servermultitool.core.alert.DiscordWebhookSink;
import servermultitool.core.config.SectionReader;
import servermultitool.core.module.ModuleSettingsParser;

/** Reads {@link CardSettings} from {@code status-card.json}; a bad part is skipped with one warning, the rest counts. */
public final class CardSettingsParser implements ModuleSettingsParser<CardSettings> {
    static final int MAX_BOXES = 25;
    private static final Pattern COLOR = Pattern.compile("#?([0-9A-Fa-f]{6})");

    @Override
    public CardSettings read(SectionReader r) {
        Optional<URI> webhook = webhook(r);
        String address = r.stringKey("address", "",
                "The address players join with, for {address}. Empty = the Address box is left out.").strip();
        int refresh = r.intKey("refreshSeconds", 60, 30, 3600, "30-3600", "How often the card updates, in seconds.");
        ZoneId zone = zone(r);
        int names = r.intKey("maxPlayerNames", 20, 1, 100, "1-100", "The most names {player_names} lists.");
        CardLook online = look(r.section("online"), CardLook.ONLINE, true);
        CardLook offline = look(r.section("offline"), CardLook.OFFLINE, false);
        r.sectionHelp("online", "---------- The card while the server is ONLINE ----------");
        r.sectionHelp("offline", "---------- The card while the server is OFFLINE: the same parts as above ----------");

        Set<String> unknown = new TreeSet<>(CardTemplate.unknown(online));
        unknown.addAll(CardTemplate.unknown(offline));
        if (!unknown.isEmpty()) {
            r.warnKey("looks", "use {" + String.join("}, {", unknown)
                    + "}, which this version does not know; shown as typed (the top of the file lists what you can use)");
        }
        return new CardSettings(webhook, address, refresh, zone, names, online, offline);
    }

    private static Optional<URI> webhook(SectionReader r) {
        String text = r.stringKey("webhook", "",
                "The webhook link of the channel the card goes in. Empty = no card. The alert webhooks in\n"
                        + "config.json are not used for the card.\n"
                        + "To get a link: in Discord open the channel settings > Integrations > Webhooks > New Webhook >\n"
                        + "Copy Webhook URL. The card shows the name and picture you give the webhook there.");
        Optional<URI> link = WebhookLink.parse(text);
        if (link.isEmpty() && !text.isBlank()) {
            // never the value: it may be most of a secret link
            r.warnKey("webhook", "must be a Discord webhook link (https://discord.com/api/webhooks/...); no card is sent");
        }
        return link;
    }

    private static ZoneId zone(SectionReader r) {
        String text = r.stringKey("timeZone", "",
                "\"Today\" starts over at midnight in this time zone, such as \"America/New_York\".\n"
                        + "Empty = the time zone of the machine the server runs on.").strip();
        if (!text.isEmpty()) {
            try {
                return ZoneId.of(text);
            } catch (DateTimeException e) {
                r.warnKey("timeZone", "is not a time zone such as \"America/New_York\"; using the machine's own");
            }
        }
        return ZoneId.systemDefault();
    }

    /** {@code explain}: the full help, which only the first look in the file gets. */
    private static CardLook look(SectionReader r, CardLook def, boolean explain) {
        String message = r.stringKey("message", def.message(), "Plain text above the card. Empty = none.");
        String title = r.stringKey("title", def.title(), explain
                ? "The top line. {server} is \"server\" in config.json." : "The top line.");
        String titleLink = link(r, "titleLink", "A web page the title opens when clicked. Empty = none.");
        OptionalInt color = color(r, def);
        List<String> lines = r.stringListKey("lines", def.lines(), explain
                ? "Plain lines of text under the title, one entry per line. [] = none. Example:\n"
                        + "  \"lines\": [\n"
                        + "    \"Online Players: {online_players}\",\n"
                        + "    \"TPS: {TPS}   MSPT: {MSPT}\"\n"
                        + "  ],"
                : "Plain lines of text under the title. [] = none.");
        List<CardBox> boxes = boxes(r, def.boxes(), explain);
        String small = link(r, "smallPicture", "Link to a small picture in the top right corner. Empty = none.");
        String big = link(r, "bigPicture", "Link to a big picture at the bottom. Empty = none.");
        String footer = r.stringKey("footer", def.footer(), "The bottom line. Empty = none.");
        String icon = link(r, "footerIcon", "Link to a tiny picture next to the footer. Empty = none.");
        boolean time = r.boolKey("showTime", def.showTime(), "Show the time of the last update at the bottom.");
        return new CardLook(message, title, titleLink, color, lines, boxes, small, big, footer, icon, time);
    }

    private static OptionalInt color(SectionReader r, CardLook def) {
        String text = r.stringKey("color", String.format("#%06X", def.color().orElseThrow()),
                "The stripe on the left, as #RRGGBB. Empty = Discord's own gray.").strip();
        if (text.isEmpty()) {
            return OptionalInt.empty();
        }
        var m = COLOR.matcher(text);
        if (m.matches()) {
            return OptionalInt.of(Integer.parseInt(m.group(1), 16));
        }
        r.warnKey("color", "must be a color such as \"#2ECC71\"; showing none");
        return OptionalInt.empty();
    }

    private static String link(SectionReader r, String key, String help) {
        String text = r.stringKey(key, "", help).strip();
        if (text.isEmpty() || DiscordWebhookSink.parseUrl(text).isPresent()) {
            return text;
        }
        r.warnKey(key, "must be a web link (https://...); leaving it out");
        return "";
    }

    private static List<CardBox> boxes(SectionReader r, List<CardBox> def, boolean explain) {
        List<Map<String, Object>> defaults = new ArrayList<>();
        for (CardBox b : def) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", b.name());
            m.put("value", b.value());
            m.put("inline", b.inline());
            defaults.add(m);
        }
        List<Map<String, Object>> entries = r.objectListKey("boxes", defaults, explain
                ? "The boxes, in order, up to 25. Remove, add or move rows as you like. [] = none.\n"
                        + "\"inline\": true puts boxes side by side, up to three in a row."
                : "The boxes, in order. [] = none.");
        List<CardBox> out = new ArrayList<>();
        for (int i = 0; i < entries.size(); i++) {
            Map<String, Object> e = entries.get(i);
            if (e.isEmpty()) {
                continue; // not an object: the reader warned already
            }
            String entry = "entry " + (i + 1);
            Object name = e.getOrDefault("name", "");
            Object inline = e.getOrDefault("inline", false);
            if (!(name instanceof String n) || !(e.get("value") instanceof String v)) {
                r.warnKey("boxes", entry + " needs a \"name\" and a \"value\", both text in quotes; skipping it");
                continue;
            }
            if (!(inline instanceof Boolean)) {
                r.warnKey("boxes", entry + ": \"inline\" must be true or false; using false");
            }
            if (out.size() == MAX_BOXES) {
                r.warnKey("boxes", "has more than " + MAX_BOXES + " entries, which is all Discord shows; leaving out the rest");
                break;
            }
            out.add(new CardBox(n, v, Boolean.TRUE.equals(inline)));
        }
        return out;
    }
}
