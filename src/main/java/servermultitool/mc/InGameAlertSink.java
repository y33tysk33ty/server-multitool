package servermultitool.mc;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.Style;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.server.permission.PermissionAPI;
import servermultitool.ServerMultiTool;
import servermultitool.core.alert.Alert;
import servermultitool.core.alert.AlertSink;
import servermultitool.core.alert.Channel;
import servermultitool.core.alert.Severity;
import servermultitool.core.text.Texts;

/** Sends alerts as chat messages to every online player allowed to receive them. */
public final class InGameAlertSink implements AlertSink {
    private final MinecraftServer server;
    private final Texts texts;
    private volatile boolean failing;

    public InGameAlertSink(MinecraftServer server, Texts texts) {
        this.server = server;
        this.texts = texts;
    }

    @Override
    public Channel channel() {
        return Channel.IN_GAME;
    }

    @Override
    public void deliver(Alert alert) {
        if (!server.isRunning()) {
            return;
        }
        server.execute(() -> {
            try {
                send(alert);
                failing = false;
            } catch (Exception | LinkageError e) {
                if (!failing) {
                    failing = true;
                    ServerMultiTool.LOGGER.warn("In-game alert delivery failed: {}", e.getClass().getSimpleName());
                }
            }
        });
    }

    private void send(Alert alert) {
        if (!server.isRunning()) {
            return;
        }
        List<Component> lines = lines(texts, alert);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (PermissionAPI.getPermission(player, SmtPermissions.ALERTS_RECEIVE)) {
                lines.forEach(player::sendSystemMessage);
            }
        }
    }

    /** The chat lines for an alert (title, body, place, fix buttons, report file), as staff see them in game. */
    public static List<Component> lines(Texts texts, Alert alert) {
        Component head = Component.literal(texts.get("chat.prefix") + " ").withStyle(ChatFormatting.GRAY)
                .append(Component.literal(alert.severity().name() + " ").withStyle(color(alert.severity())))
                .append(Component.literal(alert.title()).withStyle(ChatFormatting.BOLD));
        List<Component> lines = new ArrayList<>();
        lines.add(head);
        if (alert.body() != null && !alert.body().isBlank()) {
            lines.add(Component.literal(alert.body()));
        }
        alert.location().ifPresent(l -> lines.add(Component.literal(texts.get("alert.location", l.describe()))));
        for (var fix : alert.fixes()) {
            if (fix.clickCommand().isPresent()) {
                lines.add(Component.literal(texts.get("alert.fix.button", fix.description()))
                        .withStyle(Style.EMPTY.withColor(ChatFormatting.GREEN)
                                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, fix.clickCommand().get()))
                                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                                        Component.literal(texts.get("alert.fix.hover"))))));
            } else {
                lines.add(Component.literal(texts.get("alert.fix", fix.description())));
            }
        }
        alert.reportFile().ifPresent(r -> lines.add(Component.literal(texts.get("alert.report", r))));
        return lines;
    }

    private static ChatFormatting color(Severity s) {
        return switch (s) {
            case INFO -> ChatFormatting.AQUA;
            case WARNING -> ChatFormatting.YELLOW;
            case CRITICAL -> ChatFormatting.RED;
        };
    }
}
