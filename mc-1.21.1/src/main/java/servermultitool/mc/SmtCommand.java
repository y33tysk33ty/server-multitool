package servermultitool.mc;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.tree.LiteralCommandNode;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.server.permission.nodes.PermissionNode;
import servermultitool.ServerMultiTool;
import servermultitool.ServerMultiTool.Runtime;
import servermultitool.core.activity.ActivityEntry;
import servermultitool.core.alert.Alert;
import servermultitool.core.alert.AlertEvent;
import servermultitool.core.alert.AlertSamples;
import servermultitool.core.alert.AlertSink;
import servermultitool.core.alert.Channel;
import servermultitool.core.alert.DiscordRouter;
import servermultitool.core.alert.Location;
import servermultitool.core.alert.Severity;
import servermultitool.core.alert.SuggestedFix;
import servermultitool.core.config.ReloadReply;
import servermultitool.core.module.ModuleState;
import servermultitool.core.text.Ago;
import servermultitool.core.text.Texts;
import servermultitool.mc.blocklog.BlockLogCommands;
import servermultitool.mc.crash.CrashTestCommand;
import servermultitool.mc.lag.LagCommands;

/** The /servermultitool command tree, with /smt as an alias. */
public final class SmtCommand {
    private static final int REPORT_LINES = 40;
    private static final int REPORT_LIST = 10;
    private static final int ACTIVITY_LIMIT = 10;

    /** A command body that gets the running services. */
    public interface Handler {
        int run(CommandContext<CommandSourceStack> ctx, Runtime rt) throws Exception;
    }

    private SmtCommand() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        LiteralArgumentBuilder<CommandSourceStack> root = Commands.literal("servermultitool")
                .then(sub("modules", SmtPermissions.ADMIN).executes(c -> guarded(c, SmtCommand::modules)))
                .then(sub("reload", SmtPermissions.ADMIN).executes(c -> guarded(c, SmtCommand::reload)))
                .then(sub("reports", SmtPermissions.REPORTS_VIEW)
                        .executes(c -> guarded(c, SmtCommand::reports))
                        .then(Commands.literal("view")
                                .requires(requires(SmtPermissions.REPORTS_VIEW))
                                .then(RequiredArgumentBuilder
                                        .<CommandSourceStack, String>argument("name", StringArgumentType.greedyString())
                                        .requires(requires(SmtPermissions.REPORTS_VIEW))
                                        .executes(c -> guarded(c, SmtCommand::viewReport)))))
                .then(Commands.literal("alert").requires(requires(SmtPermissions.ADMIN))
                        .then(alertTestNode(sub("test", SmtPermissions.ADMIN))))
                .then(Commands.literal("activity").requires(requires(SmtPermissions.ADMIN))
                        .then(sub("near", SmtPermissions.ADMIN)
                                .then(RequiredArgumentBuilder
                                        .<CommandSourceStack, Integer>argument("radius",
                                                IntegerArgumentType.integer(1, 64))
                                        .requires(requires(SmtPermissions.ADMIN))
                                        .executes(c -> guarded(c, SmtCommand::activityNear)))))
                .then(LagCommands.node())
                .then(LagCommands.fixNode())
                .then(BlockLogCommands.node());
        if (CrashTestCommand.enabled()) { // test-only; never registered without -Dservermultitool.crashtest=true
            root.then(CrashTestCommand.node());
        }
        LiteralCommandNode<CommandSourceStack> main = dispatcher.register(root);
        dispatcher.register(Commands.literal("smt").redirect(main));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> alertTestNode(
            LiteralArgumentBuilder<CommandSourceStack> node) {
        return node.executes(c -> guarded(c, SmtCommand::alertTest))
                .then(RequiredArgumentBuilder.<CommandSourceStack, String>argument("event", StringArgumentType.word())
                        .requires(requires(SmtPermissions.ADMIN))
                        .suggests((c, b) -> SharedSuggestionProvider.suggest(
                                Arrays.stream(AlertEvent.values()).map(AlertEvent::id), b))
                        .executes(c -> guarded(c, SmtCommand::alertTestEvent)));
    }

    public static LiteralArgumentBuilder<CommandSourceStack> sub(String name, PermissionNode<Boolean> node) {
        return Commands.literal(name).requires(requires(node));
    }

    public static Predicate<CommandSourceStack> requires(PermissionNode<Boolean> node) {
        return src -> SmtPermissions.check(src, node);
    }

    public static int guarded(CommandContext<CommandSourceStack> ctx, Handler handler)
            throws CommandSyntaxException {
        CommandSourceStack src = ctx.getSource();
        try {
            Optional<Runtime> rt = ServerMultiTool.runtime();
            if (rt.isEmpty()) {
                src.sendFailure(Component.literal(Texts.loadDefault().get("cmd.runtimeMissing")));
                return 0;
            }
            return handler.run(ctx, rt.get());
        } catch (CommandSyntaxException e) {
            throw e;
        } catch (Exception e) {
            ServerMultiTool.LOGGER.warn("Command failed: {}", e.getClass().getSimpleName());
            try {
                src.sendFailure(Component.literal(ServerMultiTool.runtime().map(r -> r.texts().get("cmd.failed"))
                        .orElse("Command failed.")));
            } catch (Exception ignored) {
                // nothing more we can do
            }
            return 0;
        }
    }

    public static void reply(CommandSourceStack src, String text) {
        src.sendSuccess(() -> Component.literal(text), false);
    }

    private static int modules(CommandContext<CommandSourceStack> ctx, Runtime rt) {
        CommandSourceStack src = ctx.getSource();
        Texts t = rt.texts();
        Map<String, ModuleState> states = rt.modules().states();
        if (states.isEmpty()) {
            reply(src, t.get("cmd.modules.none"));
            return 1;
        }
        reply(src, t.get("cmd.modules.header"));
        for (Map.Entry<String, ModuleState> e : states.entrySet()) {
            String state = e.getValue().name();
            if (e.getValue() == ModuleState.FAILED) {
                state += " (" + rt.modules().failureReason(e.getKey()).orElse("unknown") + ")";
            }
            reply(src, t.get("cmd.modules.line", e.getKey(), state));
        }
        return states.size();
    }

    private static int reload(CommandContext<CommandSourceStack> ctx, Runtime rt) {
        Optional<List<String>> unreadable = ServerMultiTool.reload();
        Texts t = ServerMultiTool.runtime().map(Runtime::texts).orElse(rt.texts());
        if (unreadable.isEmpty()) {
            ctx.getSource().sendFailure(Component.literal(t.get("cmd.reload.failed")));
            return 0;
        }
        ReloadReply.lines(t, unreadable.get()).forEach(line -> reply(ctx.getSource(), line));
        return 1;
    }

    private static int reports(CommandContext<CommandSourceStack> ctx, Runtime rt) {
        CommandSourceStack src = ctx.getSource();
        List<String> names = rt.reports().listNewest(REPORT_LIST);
        if (names.isEmpty()) {
            reply(src, rt.texts().get("cmd.reports.none"));
            return 0;
        }
        reply(src, rt.texts().get("cmd.reports.header"));
        names.forEach(n -> reply(src, n));
        return names.size();
    }

    private static int viewReport(CommandContext<CommandSourceStack> ctx, Runtime rt) {
        CommandSourceStack src = ctx.getSource();
        String name = StringArgumentType.getString(ctx, "name");
        Optional<String> content = rt.reports().read(name);
        if (content.isEmpty()) {
            src.sendFailure(Component.literal(rt.texts().get("cmd.reports.notFound")));
            return 0;
        }
        reply(src, rt.texts().get("cmd.reports.viewHeader", name));
        String[] lines = content.get().split("\\R", -1);
        int shown = Math.min(lines.length, REPORT_LINES);
        for (int i = 0; i < shown; i++) {
            reply(src, lines[i]);
        }
        if (lines.length > REPORT_LINES) {
            reply(src, rt.texts().get("cmd.reports.truncated", REPORT_LINES));
        }
        return 1;
    }

    private static int alertTest(CommandContext<CommandSourceStack> ctx, Runtime rt) {
        CommandSourceStack src = ctx.getSource();
        Texts t = rt.texts();
        Optional<Location> where = Optional.empty();
        if (src.getEntity() instanceof ServerPlayer p) {
            where = Optional.of(new Location(p.level().dimension().location().toString(),
                    p.blockPosition().getX(), p.blockPosition().getY(), p.blockPosition().getZ()));
        }
        rt.alerts().sendForced(new Alert("core", Severity.WARNING, t.get("cmd.alerttest.title"),
                t.get("cmd.alerttest.body"), where, List.of(new SuggestedFix(t.get("cmd.alerttest.fix"))),
                Optional.empty(), "core:test", Optional.of(AlertEvent.TEST), Map.of()));
        reply(src, t.get("cmd.alerttest.sent"));
        return 1;
    }

    private static int alertTestEvent(CommandContext<CommandSourceStack> ctx, Runtime rt) {
        CommandSourceStack src = ctx.getSource();
        Texts t = rt.texts();
        String id = StringArgumentType.getString(ctx, "event");
        Optional<AlertEvent> event = AlertEvent.byId(id);
        if (event.isEmpty()) {
            reply(src, t.get("cmd.alerttest.unknownEvent", id));
            return 0;
        }
        boolean discordOn = rt.settings().channels().get(Channel.DISCORD).enabled();
        DiscordRouter router = null;
        for (AlertSink sink : rt.alerts().sinks()) {
            if (sink instanceof DiscordRouter r) {
                router = r;
            }
        }
        if (!discordOn || router == null) {
            reply(src, t.get("cmd.alerttest.discordOff"));
            return 0;
        }
        DiscordRouter.TestOutcome outcome = router.sendTest(AlertSamples.sampleAlert(event.get(), t), true);
        switch (outcome) {
            case SENT -> reply(src, t.get("cmd.alerttest.eventSent", id));
            case DISCORD_OFF -> reply(src, t.get("cmd.alerttest.discordOff"));
            case EVENT_OFF -> reply(src, t.get("cmd.alerttest.eventOff", id));
            case NO_WEBHOOK -> reply(src, t.get("cmd.alerttest.noWebhook", id));
        }
        return outcome == DiscordRouter.TestOutcome.SENT ? 1 : 0;
    }

    private static int activityNear(CommandContext<CommandSourceStack> ctx, Runtime rt) throws Exception {
        CommandSourceStack src = ctx.getSource();
        ServerPlayer p = src.getPlayerOrException();
        int radius = IntegerArgumentType.getInteger(ctx, "radius");
        List<ActivityEntry> found = rt.history().lastInteractionsNear(p.level().dimension().location().toString(),
                p.blockPosition().getX(), p.blockPosition().getY(), p.blockPosition().getZ(), radius,
                ACTIVITY_LIMIT);
        if (found.isEmpty()) {
            reply(src, rt.texts().get("cmd.activity.none"));
            return 0;
        }
        reply(src, rt.texts().get("cmd.activity.header", radius));
        long now = System.currentTimeMillis();
        for (ActivityEntry e : found) {
            reply(src, rt.texts().get("cmd.activity.line", e.playerName(), e.type().name(), e.target(),
                    Ago.seconds(now - e.timeMillis())));
        }
        return found.size();
    }
}
