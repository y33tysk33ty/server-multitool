package servermultitool.core.statuscard;

import java.util.List;
import java.util.OptionalInt;

/** How a card looks, with placeholders in its texts or already filled. An empty text means that part is not shown. */
public record CardLook(String message, String title, String titleLink, OptionalInt color, List<String> lines,
                       List<CardBox> boxes, String smallPicture, String bigPicture, String footer, String footerIcon,
                       boolean showTime) {
    private static final CardBox TODAY =
            new CardBox("Today", "{chat_today} · {players_today} · peak {peak_today} online", false);
    private static final CardBox ADDRESS = new CardBox("Address", "`{address}`", false);

    public static final CardLook ONLINE = standard(0x2ECC71, List.of(
            new CardBox("Status", "🟢 Online", true),
            new CardBox("Players Online", "{online_players}", true),
            new CardBox("Server Uptime", "{uptime}", true),
            new CardBox("Server Version", "{loader} · Minecraft {minecraft}", true),
            new CardBox("TPS / MSPT", "{tps} TPS · {mspt}", true),
            TODAY, ADDRESS));
    public static final CardLook OFFLINE = standard(0xE74C3C, List.of(
            new CardBox("Status", "🔴 Offline", true), TODAY, ADDRESS));

    public CardLook {
        lines = List.copyOf(lines);
        boxes = List.copyOf(boxes);
    }

    private static CardLook standard(int color, List<CardBox> boxes) {
        return new CardLook("", "{server}", "", OptionalInt.of(color), List.of(), boxes, "", "", "Updated", "", true);
    }
}
