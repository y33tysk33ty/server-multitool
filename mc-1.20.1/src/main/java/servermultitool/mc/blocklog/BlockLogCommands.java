package servermultitool.mc.blocklog;

import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.DimensionArgument;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.GameProfileCache;
import net.minecraftforge.server.permission.PermissionAPI;
import servermultitool.ServerMultiTool;
import servermultitool.ServerMultiTool.Runtime;
import servermultitool.core.alert.Location;
import servermultitool.core.blocklog.BlockLogRecord;
import servermultitool.core.blocklog.BlockLogSettings;
import servermultitool.core.blocklog.BlockLogStore;
import servermultitool.core.blocklog.BlockLogWriter;
import servermultitool.core.blocklog.Position;
import servermultitool.core.blocklog.ResultFormatter;
import servermultitool.core.blocklog.ResultLine;
import servermultitool.core.blocklog.ResultPages;
import servermultitool.core.blocklog.SearchCompletion;
import servermultitool.core.blocklog.SearchParser;
import servermultitool.core.blocklog.SearchQuery;
import servermultitool.core.blocklog.StatusLines;
import servermultitool.core.lag.fix.FixKind;
import servermultitool.core.lag.fix.FixOutcome;
import servermultitool.core.lag.fix.FixTarget;
import servermultitool.core.lag.fix.ProtectionRules;
import servermultitool.core.text.Texts;
import servermultitool.mc.SmtCommand;
import servermultitool.mc.SmtPermissions;
import servermultitool.mc.lag.FixExecutor;

/**
 * {@code /smt blocklog inspect|search|page|status|tp}. Every subcommand needs {@code blocklog.lookup}; the console
 * may use all but inspect and tp. {@code rollback} and {@code undo} ({@link RollbackCommands}) need
 * {@code blocklog.rollback} instead. Database reads run on the Block Log search thread and the reply is sent from the
 * server thread when ready. Coordinates in result lines are clickable (teleport) for players with
 * {@code fix.apply}.
 */
public final class BlockLogCommands {
    /** The one last-result slot shared by the console and other non-player senders. */
    private static final String CONSOLE_SLOT = "#console";

    private BlockLogCommands() {
    }

    /** Where replies go: a command sender, or an inspecting player. Server thread only. */
    private interface Out {
        void line(Component c);

        void fail(String text);
    }

    public static LiteralArgumentBuilder<CommandSourceStack> node() {
        return Commands.literal("blocklog")
                .requires(src -> SmtPermissions.check(src, SmtPermissions.BLOCKLOG_LOOKUP)
                        || SmtPermissions.check(src, SmtPermissions.BLOCKLOG_ROLLBACK))
                .then(RollbackCommands.rollbackNode())
                .then(RollbackCommands.undoNode())
                .then(SmtCommand.sub("inspect", SmtPermissions.BLOCKLOG_LOOKUP)
                        .executes(c -> SmtCommand.guarded(c, BlockLogCommands::inspect)))
                .then(SmtCommand.sub("search", SmtPermissions.BLOCKLOG_LOOKUP)
                        .executes(c -> SmtCommand.guarded(c, (ctx, rt) -> search(ctx, rt, "")))
                        .then(RequiredArgumentBuilder
                                .<CommandSourceStack, String>argument("filters", StringArgumentType.greedyString())
                                .requires(SmtCommand.requires(SmtPermissions.BLOCKLOG_LOOKUP))
                                .suggests(BlockLogCommands::suggestFilters)
                                .executes(c -> SmtCommand.guarded(c, (ctx, rt) ->
                                        search(ctx, rt, StringArgumentType.getString(ctx, "filters"))))))
                .then(SmtCommand.sub("page", SmtPermissions.BLOCKLOG_LOOKUP)
                        .then(RequiredArgumentBuilder
                                .<CommandSourceStack, Integer>argument("page", IntegerArgumentType.integer(1))
                                .requires(SmtCommand.requires(SmtPermissions.BLOCKLOG_LOOKUP))
                                .executes(c -> SmtCommand.guarded(c, BlockLogCommands::page))))
                .then(SmtCommand.sub("status", SmtPermissions.BLOCKLOG_LOOKUP)
                        .executes(c -> SmtCommand.guarded(c, BlockLogCommands::status)))
                .then(Commands.literal("tp").requires(BlockLogCommands::mayTeleport)
                        .then(Commands.argument("x", IntegerArgumentType.integer())
                                .requires(BlockLogCommands::mayTeleport)
                                .then(Commands.argument("y", IntegerArgumentType.integer())
                                        .requires(BlockLogCommands::mayTeleport)
                                        .then(Commands.argument("z", IntegerArgumentType.integer())
                                                .requires(BlockLogCommands::mayTeleport)
                                                .then(Commands.argument("world", DimensionArgument.dimension())
                                                        .requires(BlockLogCommands::mayTeleport)
                                                        .executes(c -> SmtCommand.guarded(c,
                                                                BlockLogCommands::teleport)))))));
    }

    /** Completes the last filter word typed (see {@link SearchCompletion}). */
    static CompletableFuture<Suggestions> suggestFilters(CommandContext<CommandSourceStack> ctx,
            SuggestionsBuilder builder) {
        SearchCompletion.Suggestions s =
                SearchCompletion.suggest(builder.getRemaining(), ctx.getSource().getOnlinePlayerNames());
        SuggestionsBuilder last = builder.createOffset(builder.getStart() + s.start());
        s.words().forEach(last::suggest);
        return last.buildFuture();
    }

    private static boolean mayTeleport(CommandSourceStack src) {
        return SmtPermissions.check(src, SmtPermissions.BLOCKLOG_LOOKUP)
                && SmtPermissions.check(src, SmtPermissions.FIX_APPLY);
    }

    // ---- subcommands (server thread) ----

    private static int inspect(CommandContext<CommandSourceStack> ctx, Runtime rt) {
        CommandSourceStack src = ctx.getSource();
        Texts t = rt.texts();
        Optional<BlockLogModule> m = available(src, t);
        if (m.isEmpty()) {
            return 0;
        }
        if (!(src.getEntity() instanceof ServerPlayer player)) {
            src.sendFailure(Component.literal(t.get("blocklog.inspect.playersOnly")));
            return 0;
        }
        InspectMode im = m.get().inspectMode();
        if (im == null) {
            src.sendFailure(Component.literal(unavailableText(t, m)));
            return 0;
        }
        boolean on = im.toggle(player.getUUID());
        SmtCommand.reply(src, t.get(on ? "blocklog.inspect.on" : "blocklog.inspect.off"));
        return 1;
    }

    private static int search(CommandContext<CommandSourceStack> ctx, Runtime rt, String filters) {
        CommandSourceStack src = ctx.getSource();
        Texts t = rt.texts();
        Optional<BlockLogModule> found = available(src, t);
        if (found.isEmpty()) {
            return 0;
        }
        BlockLogModule m = found.get();
        Optional<Position> here = Optional.empty();
        if (src.getEntity() instanceof ServerPlayer p) {
            here = Optional.of(new Position(p.level().dimension().location().toString(),
                    p.blockPosition().getX(), p.blockPosition().getY(), p.blockPosition().getZ()));
        }
        MinecraftServer server = src.getServer();
        Map<String, UUID> online = new HashMap<>();
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            online.put(p.getGameProfile().getName().toLowerCase(Locale.ROOT), p.getUUID());
        }
        GameProfileCache cache = server.getProfileCache();
        long now = m.clock().millis();
        BlockLogSettings settings = m.settings();
        Optional<Position> where = here;
        // parsed on the search thread: an unknown player name may need a profile lookup
        lookup(m, server, senderKey(src), clickable(src), out(src),
                () -> SearchParser.parse(filters, now, where, settings, name -> playerKey(m, online, cache, name)));
        return 1;
    }

    private static int page(CommandContext<CommandSourceStack> ctx, Runtime rt) {
        CommandSourceStack src = ctx.getSource();
        Texts t = rt.texts();
        Optional<BlockLogModule> m = available(src, t);
        if (m.isEmpty()) {
            return 0;
        }
        int page = IntegerArgumentType.getInteger(ctx, "page");
        Optional<ResultPages> last = m.get().lastResults().get(senderKey(src), m.get().clock().millis());
        if (last.isEmpty()) {
            src.sendFailure(Component.literal(t.get("blocklog.page.none")));
            return 0;
        }
        if (!last.get().hasPage(page)) {
            src.sendFailure(Component.literal(t.get("blocklog.page.missing", page, last.get().pageCount())));
            return 0;
        }
        sendPage(out(src), last.get(), page, clickable(src), t);
        return 1;
    }

    private static int status(CommandContext<CommandSourceStack> ctx, Runtime rt) {
        CommandSourceStack src = ctx.getSource();
        Texts t = rt.texts();
        Optional<BlockLogModule> found = available(src, t);
        if (found.isEmpty()) {
            return 0;
        }
        BlockLogModule m = found.get();
        MinecraftServer server = src.getServer();
        Out out = out(src);
        boolean queued = m.submitLookup(() -> {
            try {
                Optional<BlockLogStore> store = m.store();
                BlockLogWriter w = m.writer();
                if (store.isEmpty() || w == null) {
                    server.execute(() -> out.fail(unavailableText(t, Optional.of(m))));
                    return;
                }
                BlockLogStore s = store.get();
                BlockLogSettings settings = m.settings();
                List<String> lines = StatusLines.lines(t, s.count(), s.fileSizeBytes(), s.oldestMillis(),
                        m.clock().millis(), w.queued(), w.dropped(), s.payloadBytes(), settings.contentsMaxMB(),
                        s.payloadsFull(settings.contentsMaxBytes()));
                server.execute(() -> lines.forEach(l -> out.line(Component.literal(l))));
            } catch (Exception | LinkageError e) {
                failed(server, out, t, e);
            }
        });
        if (!queued) {
            out.fail(unavailableText(t, Optional.of(m)));
            return 0;
        }
        return 1;
    }

    private static int teleport(CommandContext<CommandSourceStack> ctx, Runtime rt) throws Exception {
        CommandSourceStack src = ctx.getSource();
        Texts t = rt.texts();
        if (available(src, t).isEmpty()) {
            return 0;
        }
        if (!(src.getEntity() instanceof ServerPlayer player)) {
            src.sendFailure(Component.literal(t.get("blocklog.tp.playersOnly")));
            return 0;
        }
        ServerLevel level = DimensionArgument.getDimension(ctx, "world");
        String world = level.dimension().location().toString();
        int x = IntegerArgumentType.getInteger(ctx, "x");
        int y = IntegerArgumentType.getInteger(ctx, "y");
        int z = IntegerArgumentType.getInteger(ctx, "z");
        // the Lag Detective teleport: picks a safe spot to stand at or above the target
        FixOutcome outcome = new FixExecutor(src.getServer(), 0, new ProtectionRules(List.of()))
                .execute(new FixTarget(FixKind.TELEPORT, world, x, y, z, "", ""), player);
        if (!outcome.done()) {
            src.sendFailure(Component.literal(FixExecutor.NO_SAFE_SPOT.equals(outcome.messageKey())
                    ? t.get("blocklog.tp.noSafeSpot") : t.get(outcome.messageKey())));
            return 0;
        }
        rt.actions().record(player.getGameProfile().getName(), "teleport",
                Optional.of(new Location(world, x, y, z)), "block log");
        SmtCommand.reply(src, t.get("blocklog.tp.done", x, y, z, world));
        return 1;
    }

    // ---- inspect mode ----

    /** Runs an inspect lookup for the player and shows page 1 of it; called by {@link InspectMode}. */
    static void inspectLookup(BlockLogModule m, ServerPlayer player, SearchQuery q) {
        Out out = out(player);
        Texts t = m.texts();
        if (m.store().isEmpty()) {
            out.fail(unavailableText(t, Optional.of(m)));
            return;
        }
        lookup(m, player.getServer(), player.getUUID().toString(),
                PermissionAPI.getPermission(player, SmtPermissions.FIX_APPLY), out, () -> new SearchParser.Ok(q));
    }

    // ---- shared ----

    /**
     * Resolves the query and searches on the search thread, then (on the server thread) keeps the result as the
     * sender's last one and shows page 1.
     */
    private static void lookup(BlockLogModule m, MinecraftServer server, String sender, boolean clickable, Out out,
            Supplier<SearchParser.Result> query) {
        Texts t = m.texts();
        boolean queued = m.submitLookup(() -> {
            try {
                SearchParser.Result r = query.get();
                if (r instanceof SearchParser.Error e) {
                    server.execute(() -> out.fail(t.get(e.textKey(), e.detail())));
                    return;
                }
                SearchQuery q = ((SearchParser.Ok) r).query();
                Optional<BlockLogStore> store = m.store();
                if (store.isEmpty()) {
                    server.execute(() -> out.fail(unavailableText(t, Optional.of(m))));
                    return;
                }
                List<BlockLogRecord> records = store.get().search(q, ResultFormatter.MAX_ROWS, 0);
                ResultPages pages = ResultPages.from(records, m.clock().millis(), t);
                server.execute(() -> {
                    m.lastResults().put(sender, pages, m.clock().millis());
                    sendPage(out, pages, 1, clickable, t);
                });
            } catch (Exception | LinkageError e) {
                failed(server, out, t, e);
            }
        });
        if (!queued) {
            out.fail(unavailableText(t, Optional.of(m)));
        }
    }

    private static void failed(MinecraftServer server, Out out, Texts t, Throwable e) {
        ServerMultiTool.LOGGER.warn("Block Log lookup failed ({}).", e.getClass().getSimpleName(), e);
        server.execute(() -> out.fail(t.get("blocklog.lookup.failed")));
    }

    private static void sendPage(Out out, ResultPages pages, int page, boolean clickable, Texts t) {
        if (pages.isEmpty()) {
            out.line(Component.literal(ResultFormatter.nothingFound(t)));
            return;
        }
        out.line(Component.literal(ResultFormatter.header(page, pages.pageCount(), t)));
        for (ResultLine line : pages.page(page)) {
            out.line(lineComponent(line, clickable, t));
        }
        if (pages.truncatedOn(page)) {
            out.line(Component.literal(ResultFormatter.truncated(t)));
        } else if (page < pages.pageCount()) {
            out.line(Component.literal(t.get("blocklog.result.next", page + 1)));
        }
    }

    /** The line, with its coordinates as a teleport link when allowed. */
    private static Component lineComponent(ResultLine line, boolean clickable, Texts t) {
        int at = clickable ? line.coordinatesIndex() : -1;
        if (at < 0) {
            return Component.literal(line.text());
        }
        String coords = line.coordinates();
        Position p = line.at();
        String command = "/smt blocklog tp " + p.x() + " " + p.y() + " " + p.z() + " " + p.world();
        MutableComponent link = Component.literal(coords).withStyle(Style.EMPTY
                .withColor(ChatFormatting.AQUA)
                .withUnderlined(true)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                        Component.literal(t.get("blocklog.tp.hover")))));
        return Component.literal(line.text().substring(0, at)).append(link)
                .append(Component.literal(line.text().substring(at + coords.length())));
    }

    /** The running, working module; otherwise replies {@code blocklog.unavailable} and returns empty. */
    static Optional<BlockLogModule> available(CommandSourceStack src, Texts t) {
        Optional<BlockLogModule> m = BlockLogModule.current();
        if (m.isEmpty() || m.get().store().isEmpty()) {
            src.sendFailure(Component.literal(unavailableText(t, m)));
            return Optional.empty();
        }
        return m;
    }

    static String unavailableText(Texts t, Optional<BlockLogModule> m) {
        String reason = m.flatMap(BlockLogModule::unavailableReason).orElse(t.get("blocklog.unavailable.off"));
        return t.get("blocklog.unavailable", reason);
    }

    static Optional<String> playerKey(BlockLogModule m, Map<String, UUID> online, GameProfileCache cache, String name) {
        UUID id = online.get(name.toLowerCase(Locale.ROOT));
        if (id != null) {
            return Optional.of(id.toString());
        }
        Optional<String> known = cache == null ? Optional.empty()
                : cache.get(name).map(GameProfile::getId).map(UUID::toString);
        Optional<BlockLogStore> store = m.store();
        try {
            return store.isPresent() ? store.get().keyForName(name, known) : known;
        } catch (SQLException e) {
            return known; // the search itself then reports the problem
        }
    }

    static String senderKey(CommandSourceStack src) {
        return src.getEntity() instanceof ServerPlayer p ? p.getUUID().toString() : CONSOLE_SLOT;
    }

    /** Only players can click, and only those allowed to teleport. */
    private static boolean clickable(CommandSourceStack src) {
        return src.getEntity() instanceof ServerPlayer && SmtPermissions.check(src, SmtPermissions.FIX_APPLY);
    }

    private static Out out(CommandSourceStack src) {
        return new Out() {
            @Override
            public void line(Component c) {
                src.sendSuccess(() -> c, false);
            }

            @Override
            public void fail(String text) {
                src.sendFailure(Component.literal(text));
            }
        };
    }

    private static Out out(ServerPlayer player) {
        return new Out() {
            @Override
            public void line(Component c) {
                player.sendSystemMessage(c);
            }

            @Override
            public void fail(String text) {
                player.sendSystemMessage(Component.literal(text).withStyle(ChatFormatting.RED));
            }
        };
    }
}
