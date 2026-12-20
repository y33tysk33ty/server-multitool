package servermultitool.core.statuscard;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** What the card remembers between restarts: its message, the webhook's number (never its link) and today's numbers. */
public final class CardState {
    /** Null when there is no card yet. */
    public String messageId;
    /** The number in the link of the webhook that posted the card; null when unknown. */
    public String webhookId;
    public final DayStats stats;

    private CardState(String messageId, String webhookId, DayStats stats) {
        this.messageId = messageId;
        this.webhookId = webhookId;
        this.stats = stats;
    }

    /** Reads the saved state; a missing or damaged file gives a fresh state for {@code today}. */
    public static CardState load(Path file, LocalDate today) {
        try {
            if (Files.exists(file)) {
                JsonObject o = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
                List<UUID> players = new ArrayList<>();
                for (JsonElement e : o.getAsJsonArray("players")) {
                    players.add(UUID.fromString(e.getAsString()));
                }
                return new CardState(text(o, "messageId"), text(o, "webhookId"),
                        new DayStats(LocalDate.parse(o.get("day").getAsString()), o.get("chatMessages").getAsInt(),
                                players, o.get("peakOnline").getAsInt()));
            }
        } catch (IOException | RuntimeException e) {
            // damaged: start over, the worst that happens is a second card
        }
        return new CardState(null, null, new DayStats(today));
    }

    private static String text(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e == null || e.isJsonNull() || e.getAsString().isBlank() ? null : e.getAsString();
    }

    public String toJson() {
        JsonObject o = new JsonObject();
        o.addProperty("messageId", messageId);
        o.addProperty("webhookId", webhookId);
        o.addProperty("day", stats.day().toString());
        o.addProperty("chatMessages", stats.chatMessages());
        o.addProperty("peakOnline", stats.peakOnline());
        JsonArray players = new JsonArray();
        stats.playerIds().forEach(id -> players.add(id.toString()));
        o.add("players", players);
        return o.toString();
    }

    /** Writes to a temporary file first, then moves it into place. */
    public static void write(Path file, String json) throws IOException {
        Files.createDirectories(file.toAbsolutePath().getParent());
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(tmp, json, StandardCharsets.UTF_8);
        try {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (java.nio.file.AtomicMoveNotSupportedException e) {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
