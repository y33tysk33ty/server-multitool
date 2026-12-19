package servermultitool.mc.playtime;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.tree.CommandNode;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import servermultitool.ServerMultiTool.Runtime;
import servermultitool.core.playtime.PlayerRecord;
import servermultitool.core.playtime.PlaytimeText;
import servermultitool.core.playtime.TimeText;
import servermultitool.mc.SmtCommand;
import servermultitool.mc.SmtPermissions;

/**
 * {@code /activetime} and {@code /afk}. Everyone may see their own time and the top list; the rest needs
 * {@code playtime.admin}. That is checked again when the command runs: FTB Ranks can be set to replace a command's own
 * check, which would open the admin part to everyone.
 */
public final class PlaytimeCommands {
    private static final String AFK = "afk";
    private static final int TOP = 10;
    /** One instance, so the live command tree can tell whether {@code /afk} is ours. */
    private static final Command<CommandSourceStack> OUR_AFK = c -> run(c, PlaytimeCommands::afk);

    private PlaytimeCommands() {
    }

    /** A command body that gets the running module. */
    private interface Body {
        int run(CommandContext<CommandSourceStack> c, Runtime rt, PlaytimeModule m) throws CommandSyntaxException;
    }

    public static void register(CommandDispatcher<CommandSourceStack> d) {
        d.register(Commands.literal("activetime")
                .executes(c -> run(c, PlaytimeCommands::own))
                .then(Commands.literal("top").executes(c -> run(c, PlaytimeCommands::top)))
                .then(SmtCommand.sub("status", SmtPermissions.PLAYTIME_ADMIN)
                        .executes(c -> admin(c, PlaytimeCommands::status)))
                .then(SmtCommand.sub("set", SmtPermissions.PLAYTIME_ADMIN).then(player().then(time()
                        .executes(c -> admin(c, (x, rt, m) -> change(x, rt, m, "set", true))))))
                .then(SmtCommand.sub("add", SmtPermissions.PLAYTIME_ADMIN).then(player().then(time()
                        .executes(c -> admin(c, (x, rt, m) -> change(x, rt, m, "add", false))))))
                .then(SmtCommand.sub("resetmilestones", SmtPermissions.PLAYTIME_ADMIN).then(player()
                        .executes(c -> admin(c, PlaytimeCommands::resetMilestones))))
                .then(SmtCommand.sub("reset", SmtPermissions.PLAYTIME_ADMIN).then(player()
                        .executes(c -> admin(c, PlaytimeCommands::reset))))
                // works for any name, also for a player called "top" or "set"
                .then(SmtCommand.sub("player", SmtPermissions.PLAYTIME_ADMIN).then(player()
                        .executes(c -> admin(c, PlaytimeCommands::other))))
                .then(player().executes(c -> admin(c, PlaytimeCommands::other))));
    }

    /** Registers {@code /afk} unless another mod has it. Called after the other mods registered theirs. */
    public static void registerAfk(CommandDispatcher<CommandSourceStack> d) {
        if (d.getRoot().getChild(AFK) == null) {
            d.register(Commands.literal(AFK).executes(OUR_AFK));
        }
    }

    /** {@code afk}, also as {@code somemod:afk}. */
    static boolean isAfk(String command) {
        return command.substring(command.indexOf(':') + 1).equals(AFK);
    }

    static boolean isOurAfk(CommandNode<CommandSourceStack> node) {
        return node.getCommand() == OUR_AFK;
    }

    private static RequiredArgumentBuilder<CommandSourceStack, String> player() {
        return Commands.argument("name", StringArgumentType.word())
                .requires(SmtCommand.requires(SmtPermissions.PLAYTIME_ADMIN))
                .suggests((c, b) -> SharedSuggestionProvider.suggest(c.getSource().getServer().getPlayerNames(), b));
    }

    private static RequiredArgumentBuilder<CommandSourceStack, String> time() {
        return Commands.argument("time", StringArgumentType.greedyString())
                .requires(SmtCommand.requires(SmtPermissions.PLAYTIME_ADMIN));
    }

    private static int run(CommandContext<CommandSourceStack> c, Body body) throws CommandSyntaxException {
        return SmtCommand.guarded(c, (ctx, rt) -> {
            Optional<PlaytimeModule> m = PlaytimeModule.current();
            if (m.isEmpty()) {
                return fail(ctx, rt, "playtime.off");
            }
            return body.run(ctx, rt, m.get());
        });
    }

    private static int admin(CommandContext<CommandSourceStack> c, Body body) throws CommandSyntaxException {
        return run(c, (ctx, rt, m) -> SmtPermissions.check(ctx.getSource(), SmtPermissions.PLAYTIME_ADMIN)
                ? body.run(ctx, rt, m) : fail(ctx, rt, "cmd.noPermission"));
    }

    private static int fail(CommandContext<CommandSourceStack> c, Runtime rt, String key, Object... args) {
        c.getSource().sendFailure(Component.literal(rt.texts().get(key, args)));
        return 0;
    }

    // ---------------------------------------------------------------- everyone

    private static int own(CommandContext<CommandSourceStack> c, Runtime rt, PlaytimeModule m)
            throws CommandSyntaxException {
        ServerPlayer p = c.getSource().getPlayerOrException();
        PlayerRecord r = m.store().getOrCreate(p.getUUID(), p.getGameProfile().getName());
        SmtCommand.reply(c.getSource(), describe(rt, m, r));
        return 1;
    }

    private static String describe(Runtime rt, PlaytimeModule m, PlayerRecord r) {
        return new PlaytimeText(rt.texts()).time(r, m.settings().milestones(), m.engine()::label);
    }

    private static int top(CommandContext<CommandSourceStack> c, Runtime rt, PlaytimeModule m) {
        var top = m.store().top(TOP);
        new PlaytimeText(rt.texts()).top(top).forEach(line -> SmtCommand.reply(c.getSource(), line));
        return top.size();
    }

    private static int afk(CommandContext<CommandSourceStack> c, Runtime rt, PlaytimeModule m)
            throws CommandSyntaxException {
        ServerPlayer p = c.getSource().getPlayerOrException();
        boolean gone = m.afk().toggle(p.getUUID());
        if (gone) {
            m.otherAfk().gone(p.getUUID(), false);
        } else {
            m.otherAfk().active(p.getUUID());
        }
        if (m.settings().afkMessages()) {
            m.announce(p, gone);
        } else {
            SmtCommand.reply(c.getSource(), rt.texts().get(gone ? "playtime.afk.self.gone" : "playtime.afk.self.back"));
        }
        return 1;
    }

    // ---------------------------------------------------------------- admins

    private static int status(CommandContext<CommandSourceStack> c, Runtime rt, PlaytimeModule m) {
        new PlaytimeText(rt.texts()).status(m.settings(), m.connector().describe())
                .forEach(line -> SmtCommand.reply(c.getSource(), line));
        return 1;
    }

    private static int other(CommandContext<CommandSourceStack> c, Runtime rt, PlaytimeModule m) {
        return withPlayer(c, rt, m, r -> SmtCommand.reply(c.getSource(),
                rt.texts().get("playtime.other", r.name(), describe(rt, m, r))));
    }

    private static int change(CommandContext<CommandSourceStack> c, Runtime rt, PlaytimeModule m, String verb,
                              boolean set) {
        String text = StringArgumentType.getString(c, "time");
        long seconds;
        try {
            seconds = set ? TimeText.parseAllowZero(text) : TimeText.parseSeconds(text);
        } catch (IllegalArgumentException e) {
            return fail(c, rt, "playtime.badTime");
        }
        BiConsumer<PlayerRecord, Long> change = set ? m.engine()::setTime : m.engine()::addTime;
        return withPlayer(c, rt, m, r -> {
            change.accept(r, seconds);
            done(c, rt, m, verb, r.name() + " " + TimeText.format(seconds) + ", now "
                    + TimeText.format(r.activeSeconds()),
                    rt.texts().get("playtime.changed", r.name(), TimeText.format(r.activeSeconds())));
        });
    }

    private static int resetMilestones(CommandContext<CommandSourceStack> c, Runtime rt, PlaytimeModule m) {
        return withPlayer(c, rt, m, r -> {
            m.engine().resetMilestones(r);
            done(c, rt, m, "resetmilestones", r.name(), rt.texts().get("playtime.resetMilestones", r.name()));
        });
    }

    private static int reset(CommandContext<CommandSourceStack> c, Runtime rt, PlaytimeModule m) {
        return withPlayer(c, rt, m, r -> {
            String before = TimeText.format(r.activeSeconds());
            m.engine().reset(r);
            done(c, rt, m, "reset", r.name() + ", was " + before,
                    new PlaytimeText(rt.texts()).reset(r, m.connector().describe()));
        });
    }

    /** Saves the change, writes it to the action log and tells staff. */
    private static void done(CommandContext<CommandSourceStack> c, Runtime rt, PlaytimeModule m, String verb,
                             String details, String reply) {
        m.saveNow();
        rt.actions().record(c.getSource().getTextName(), "playtime " + verb, Optional.empty(), details);
        c.getSource().sendSuccess(() -> Component.literal(reply), true);
    }

    /** An online player by name first (their record is made if new), else the last known name on record. */
    private static int withPlayer(CommandContext<CommandSourceStack> c, Runtime rt, PlaytimeModule m,
                                  Consumer<PlayerRecord> body) {
        String name = StringArgumentType.getString(c, "name");
        ServerPlayer online = c.getSource().getServer().getPlayerList().getPlayerByName(name);
        Optional<PlayerRecord> r = online != null
                ? Optional.of(m.store().getOrCreate(online.getUUID(), online.getGameProfile().getName()))
                : m.store().findByName(name);
        if (r.isEmpty()) {
            return fail(c, rt, "playtime.unknownPlayer", name);
        }
        body.accept(r.get());
        return 1;
    }
}
