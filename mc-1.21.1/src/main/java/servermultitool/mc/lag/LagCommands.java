package servermultitool.mc.lag;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.Style;
import net.minecraft.server.level.ServerPlayer;
import servermultitool.ServerMultiTool.Runtime;
import servermultitool.core.alert.Location;
import servermultitool.core.lag.InvestigationState;
import servermultitool.core.lag.fix.FixKind;
import servermultitool.core.lag.fix.FixFlow;
import servermultitool.core.lag.fix.FixOutcome;
import servermultitool.core.lag.fix.FixTarget;
import servermultitool.core.lag.fix.FixTokens;
import servermultitool.core.lag.fix.FreezeRegistry;
import servermultitool.core.text.Texts;
import servermultitool.mc.SmtCommand;
import servermultitool.mc.SmtPermissions;

/** {@code /smt lag ...}: start an investigation, see the status, list and undo freezes. */
public final class LagCommands {
    private LagCommands() {
    }

    public static LiteralArgumentBuilder<CommandSourceStack> node() {
        return Commands.literal("lag")
                .requires(src -> SmtPermissions.check(src, SmtPermissions.ADMIN)
                        || SmtPermissions.check(src, SmtPermissions.FIX_APPLY))
                .then(SmtCommand.sub("investigate", SmtPermissions.ADMIN)
                        .executes(c -> SmtCommand.guarded(c, LagCommands::investigate)))
                .then(SmtCommand.sub("status", SmtPermissions.ADMIN)
                        .executes(c -> SmtCommand.guarded(c, LagCommands::status)))
                .then(SmtCommand.sub("frozen", SmtPermissions.FIX_APPLY)
                        .executes(c -> SmtCommand.guarded(c, LagCommands::frozen)))
                .then(SmtCommand.sub("unfreeze", SmtPermissions.FIX_APPLY)
                        .executes(c -> SmtCommand.guarded(c, LagCommands::frozen))
                        .then(RequiredArgumentBuilder
                                .<CommandSourceStack, String>argument("id", StringArgumentType.word())
                                .suggests((c, b) -> {
                                    TickProbe.freezes.list().forEach(e -> b.suggest(e.id()));
                                    return b.buildFuture();
                                })
                                .requires(SmtCommand.requires(SmtPermissions.FIX_APPLY))
                                .executes(c -> SmtCommand.guarded(c, LagCommands::unfreeze))));
    }

    /** {@code /smt fix <token> [confirm]}: applies one suggested fix. Registered next to {@code lag} under the root. */
    public static LiteralArgumentBuilder<CommandSourceStack> fixNode() {
        return SmtCommand.sub("fix", SmtPermissions.FIX_APPLY)
                .then(RequiredArgumentBuilder.<CommandSourceStack, String>argument("token", StringArgumentType.word())
                        .requires(SmtCommand.requires(SmtPermissions.FIX_APPLY))
                        .executes(c -> SmtCommand.guarded(c, (ctx, rt) -> fix(ctx, rt, false)))
                        .then(SmtCommand.sub("confirm", SmtPermissions.FIX_APPLY)
                                .executes(c -> SmtCommand.guarded(c, (ctx, rt) -> fix(ctx, rt, true)))));
    }

    private static int fix(CommandContext<CommandSourceStack> ctx, Runtime rt, boolean confirmed) {
        CommandSourceStack src = ctx.getSource();
        Texts t = rt.texts();
        Optional<LagDetectiveModule> found = module(src, t);
        if (found.isEmpty()) {
            return 0;
        }
        LagDetectiveModule m = found.get();
        FixTokens tokens = m.fixTokens();
        if (tokens == null) {
            src.sendFailure(Component.literal(t.get("lag.fix.expired")));
            return 0;
        }
        String token = StringArgumentType.getString(ctx, "token");
        ServerPlayer player = src.getEntity() instanceof ServerPlayer p ? p : null;
        FixExecutor executor = m.fixExecutor();
        FixFlow.Result result = new FixFlow(tokens, target -> executor.execute(target, player)).apply(token, confirmed);
        switch (result.status()) {
            case EXPIRED -> {
                src.sendFailure(Component.literal(t.get("lag.fix.expired")));
                return 0;
            }
            case NEEDS_CONFIRM -> {
                FixTarget target = result.target().get();
                src.sendSuccess(() -> confirmMessage(t, target, token), false);
                return 1;
            }
            default -> {
                return reportOutcome(src, rt, result.target().get(), result.outcome());
            }
        }
    }

    private static Component confirmMessage(Texts t, FixTarget target, String token) {
        Component button = Component.literal(t.get("lag.fix.confirm.button"))
                .withStyle(Style.EMPTY.withColor(ChatFormatting.GREEN)
                        .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND,
                                "/smt fix " + token + " confirm"))
                        .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                                Component.literal(t.get("lag.fix.confirm.hover")))));
        // clearing items deletes things for good, so it has its own warning instead of the generic line
        String question = target.kind() == FixKind.CLEAR_ITEMS ? t.get("lag.fix.confirm.clear_items")
                : t.get("lag.fix.confirm", describe(t, target));
        return Component.literal(question + " ").append(button);
    }

    private static String describe(Texts t, FixTarget target) {
        return t.get("lag.fix.desc." + target.kind().name().toLowerCase(Locale.ROOT));
    }

    private static int reportOutcome(CommandSourceStack src, Runtime rt, FixTarget target, FixOutcome outcome) {
        Texts t = rt.texts();
        if (!outcome.done()) {
            src.sendFailure(Component.literal(t.get(outcome.messageKey())));
            return 0;
        }
        String actor = src.getEntity() instanceof ServerPlayer p ? p.getGameProfile().getName() : "console";
        rt.actions().record(actor, target.kind().name().toLowerCase(Locale.ROOT),
                Optional.of(new Location(target.dimension(), target.x(), target.y(), target.z())),
                outcome.affected() + " " + target.what());
        String text = t.get(outcome.messageKey(), describe(t, target), outcome.affected(), outcome.extra());
        if (outcome.messageKey().equals(FixExecutor.FROZEN)) {
            src.sendSuccess(() -> withUnfreeze(t, text, outcome.extra()), false);
        } else {
            SmtCommand.reply(src, text);
        }
        return outcome.affected();
    }

    private static Component withUnfreeze(Texts t, String text, String id) {
        Component button = Component.literal(t.get("lag.cmd.frozen.button"))
                .withStyle(Style.EMPTY.withColor(ChatFormatting.GREEN)
                        .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/smt lag unfreeze " + id))
                        .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                                Component.literal(t.get("lag.cmd.frozen.hover", id)))));
        return Component.literal(text + " ").append(button);
    }

    /** The running module, or a "Lag Detective is off." reply. */
    private static Optional<LagDetectiveModule> module(CommandSourceStack src, Texts t) {
        Optional<LagDetectiveModule> m = LagDetectiveModule.current();
        if (m.isEmpty()) {
            src.sendFailure(Component.literal(t.get("lag.cmd.off")));
        }
        return m;
    }

    private static int investigate(CommandContext<CommandSourceStack> ctx, Runtime rt) {
        CommandSourceStack src = ctx.getSource();
        Texts t = rt.texts();
        Optional<LagDetectiveModule> m = module(src, t);
        if (m.isEmpty()) {
            return 0;
        }
        if (!m.get().startManual(src)) {
            src.sendFailure(Component.literal(t.get("lag.cmd.alreadyRunning")));
            return 0;
        }
        SmtCommand.reply(src, t.get("lag.cmd.started", m.get().investigationSeconds()));
        int frozen = TickProbe.freezes.list().size();
        if (frozen > 0) {
            SmtCommand.reply(src, t.get("lag.cmd.frozen.note", frozen));
        }
        return 1;
    }

    private static int status(CommandContext<CommandSourceStack> ctx, Runtime rt) {
        CommandSourceStack src = ctx.getSource();
        Texts t = rt.texts();
        Optional<LagDetectiveModule> found = module(src, t);
        if (found.isEmpty()) {
            return 0;
        }
        LagDetectiveModule m = found.get();
        SmtCommand.reply(src, t.get("lag.cmd.status.header"));
        SmtCommand.reply(src, t.get("lag.cmd.status.speed", num(m.tpsNow()), num(m.msptNow())));
        SmtCommand.reply(src, t.get("lag.cmd.status.spark", yesNo(t, m.sparkPresent())));
        SmtCommand.reply(src, t.get("lag.cmd.status.trend", yesNo(t, m.trendSpotted())));
        Optional<InvestigationState.Running> running = m.running();
        if (running.isPresent()) {
            long left = Math.max(0, (running.get().untilMillis() - System.currentTimeMillis() + 999) / 1000);
            SmtCommand.reply(src, t.get("lag.cmd.status.running", left,
                    t.get("lag.cmd.status.reason." + running.get().reason().name().toLowerCase(Locale.ROOT))));
        } else {
            SmtCommand.reply(src, t.get("lag.cmd.status.idle"));
        }
        SmtCommand.reply(src, t.get("lag.cmd.status.frozen", TickProbe.freezes.list().size()));
        return 1;
    }

    private static int frozen(CommandContext<CommandSourceStack> ctx, Runtime rt) {
        CommandSourceStack src = ctx.getSource();
        Texts t = rt.texts();
        if (module(src, t).isEmpty()) {
            return 0;
        }
        List<FreezeRegistry.FrozenEntry> entries = TickProbe.freezes.list();
        if (entries.isEmpty()) {
            SmtCommand.reply(src, t.get("lag.cmd.frozen.none"));
            return 0;
        }
        SmtCommand.reply(src, t.get("lag.cmd.frozen.header", entries.get(0).id()));
        for (FreezeRegistry.FrozenEntry e : entries) {
            String line = e.target() == FreezeRegistry.Target.CHUNK
                    ? t.get("lag.cmd.frozen.chunk", e.id(), e.x(), e.z(),
                            new Location(e.dimension(), e.x() * 16 + 8, 0, e.z() * 16 + 8).describe())
                    : t.get("lag.cmd.frozen.blockEntity", e.id(), e.what(),
                            new Location(e.dimension(), e.x(), e.y(), e.z()).describe());
            src.sendSuccess(() -> withUnfreeze(t, line, e.id()), false);
        }
        return entries.size();
    }

    private static int unfreeze(CommandContext<CommandSourceStack> ctx, Runtime rt) {
        CommandSourceStack src = ctx.getSource();
        Texts t = rt.texts();
        if (module(src, t).isEmpty()) {
            return 0;
        }
        String id = StringArgumentType.getString(ctx, "id");
        Optional<FreezeRegistry.FrozenEntry> entry = TickProbe.freezes.list().stream()
                .filter(e -> e.id().equals(id)).findFirst();
        if (entry.isEmpty() || !TickProbe.freezes.unfreeze(id)) {
            src.sendFailure(Component.literal(t.get("lag.cmd.unfreeze.unknown", id)));
            return 0;
        }
        TickProbe.refreshFrozen();
        FreezeRegistry.FrozenEntry e = entry.get();
        Location where = e.target() == FreezeRegistry.Target.CHUNK
                ? new Location(e.dimension(), e.x() * 16 + 8, 0, e.z() * 16 + 8)
                : new Location(e.dimension(), e.x(), e.y(), e.z());
        String actor = src.getEntity() instanceof ServerPlayer p ? p.getGameProfile().getName() : "console";
        rt.actions().record(actor, "unfreeze", Optional.of(where), id);
        SmtCommand.reply(src, t.get("lag.cmd.unfreeze.done", id));
        return 1;
    }

    private static String yesNo(Texts t, boolean b) {
        return t.get(b ? "lag.cmd.yes" : "lag.cmd.no");
    }

    private static String num(double v) {
        return String.format(Locale.ROOT, "%.1f", v);
    }
}
