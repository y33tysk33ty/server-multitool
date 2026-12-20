package servermultitool.core.statuscard;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Fills the placeholders of a look. Values go in as they are and are never scanned again. A text whose placeholders are
 * all empty is left out: "Up: {uptime}" makes no sense while offline.
 */
public final class CardTemplate {
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([A-Za-z_]+)\\}");

    private CardTemplate() {
    }

    public static CardLook fill(CardLook look, Map<String, String> values) {
        List<String> lines = new ArrayList<>();
        for (String line : look.lines()) {
            if (worthShowing(line, values)) {
                lines.add(text(line, values));
            }
        }
        List<CardBox> boxes = new ArrayList<>();
        for (CardBox b : look.boxes()) {
            String value = worthShowing(b.value(), values) ? text(b.value(), values) : "";
            if (!value.isBlank()) {
                boxes.add(new CardBox(text(b.name(), values), value, b.inline()));
            }
        }
        return new CardLook(part(look.message(), values), part(look.title(), values), look.titleLink(), look.color(),
                lines, boxes, look.smallPicture(), look.bigPicture(), part(look.footer(), values), look.footerIcon(),
                look.showTime());
    }

    /** The placeholders in a look that do not exist, as typed. */
    public static Set<String> unknown(CardLook look) {
        List<String> texts = new ArrayList<>(look.lines());
        texts.addAll(List.of(look.message(), look.title(), look.footer()));
        for (CardBox b : look.boxes()) {
            texts.add(b.name());
            texts.add(b.value());
        }
        Set<String> out = new TreeSet<>();
        for (String t : texts) {
            Matcher m = PLACEHOLDER.matcher(t);
            while (m.find()) {
                if (!CardValues.NAMES.contains(key(m))) {
                    out.add(m.group(1));
                }
            }
        }
        return out;
    }

    private static String key(Matcher m) {
        return m.group(1).toLowerCase(Locale.ROOT);
    }

    private static String part(String template, Map<String, String> values) {
        return worthShowing(template, values) ? text(template, values) : "";
    }

    /** False when the text has placeholders and every one of them is empty right now. */
    private static boolean worthShowing(String template, Map<String, String> values) {
        boolean any = false;
        Matcher m = PLACEHOLDER.matcher(template);
        while (m.find()) {
            String value = values.get(key(m));
            if (value != null) {
                if (!value.isEmpty()) {
                    return true;
                }
                any = true;
            }
        }
        return !any;
    }

    private static String text(String template, Map<String, String> values) {
        return PLACEHOLDER.matcher(template).replaceAll(m -> {
            String value = values.get(m.group(1).toLowerCase(Locale.ROOT));
            return Matcher.quoteReplacement(value == null ? m.group() : value);
        });
    }
}
