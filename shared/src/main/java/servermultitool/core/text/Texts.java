package servermultitool.core.text;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/** Keyed staff-facing strings with {0}, {1}... placeholders. */
public final class Texts {
    private static final String DEFAULT_RESOURCE = "/servermultitool/text/en_us.json";

    private final Map<String, String> values;

    private Texts(Map<String, String> values) {
        this.values = values;
    }

    public static Texts load(InputStream json) {
        try (Reader reader = new InputStreamReader(json, StandardCharsets.UTF_8)) {
            JsonObject obj = JsonParser.parseReader(reader).getAsJsonObject();
            Map<String, String> map = new HashMap<>();
            obj.entrySet().forEach(e -> map.put(e.getKey(), e.getValue().getAsString()));
            return new Texts(map);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static Texts loadDefault() {
        InputStream in = Texts.class.getResourceAsStream(DEFAULT_RESOURCE);
        if (in == null) {
            throw new IllegalStateException("Missing resource " + DEFAULT_RESOURCE);
        }
        return load(in);
    }

    public String get(String key, Object... args) {
        String text = values.get(key);
        if (text == null) {
            return key;
        }
        if (args.length == 0) {
            return text;
        }
        // one pass over the template, so a value that itself looks like {1} is never filled in again
        StringBuilder out = new StringBuilder(text.length() + 16);
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (c == '{') {
                int close = text.indexOf('}', i + 1);
                if (close > i + 1 && close - i <= 4) {
                    String digits = text.substring(i + 1, close);
                    if (digits.chars().allMatch(Character::isDigit)) {
                        int n = Integer.parseInt(digits);
                        if (n < args.length) {
                            out.append(args[n]);
                            i = close + 1;
                            continue;
                        }
                    }
                }
            }
            out.append(c);
            i++;
        }
        return out.toString();
    }
}
