package servermultitool.mc.crash;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import servermultitool.ServerMultiTool.Runtime;
import servermultitool.core.text.Texts;
import servermultitool.mc.SmtCommand;

/**
 * Test-only crash trigger, {@code /smt crashtest <blockentity|entity|freeze <seconds>|oom>}. It exists only when the
 * JVM runs with {@code -Dservermultitool.crashtest=true}: without it the command is never registered, the tick
 * listener never added, and the two test mixins (own config, gated by {@code CrashTestMixinPlugin}) never applied.
 * Op level 4 only.
 *
 * <ul>
 *   <li>{@code blockentity}: the next ticking block entity throws inside vanilla's guarded tick, so vanilla writes a
 *       "Ticking block entity" crash report naming that block entity;</li>
 *   <li>{@code entity}: the same for the next ticked entity ("Ticking entity");</li>
 *   <li>{@code freeze <seconds>}: at the start of the next tick the server thread sleeps;</li>
 *   <li>{@code oom}: at the start of the next tick the server thread allocates until {@code OutOfMemoryError}.</li>
 * </ul>
 */
public final class CrashTestCommand {
    public static final String PROPERTY = "servermultitool.crashtest";
    private static final int OP_LEVEL = 4;
    private static final int MAX_FREEZE_SECONDS = 600;
    private static final int OOM_CHUNK_LONGS = 16 * 1024 * 1024; // 128 MB each

    /** Read by the test mixins on every tick; only those mixins (applied with the property alone) read them. */
    public static volatile boolean blockEntityArmed;
    public static volatile boolean entityArmed;
    private static final AtomicBoolean blockEntityOnce = new AtomicBoolean();
    private static final AtomicBoolean entityOnce = new AtomicBoolean();
    private static final AtomicInteger freezeSeconds = new AtomicInteger();
    private static final AtomicBoolean oom = new AtomicBoolean();
    private static final AtomicBoolean listenerAdded = new AtomicBoolean();

    private CrashTestCommand() {
    }

    /** True only when the JVM was started with {@code -Dservermultitool.crashtest=true}. */
    public static boolean enabled() {
        return Boolean.getBoolean(PROPERTY);
    }

    /** The command node; call only when {@link #enabled()}. Adds the tick listener once. */
    public static LiteralArgumentBuilder<CommandSourceStack> node() {
        if (listenerAdded.compareAndSet(false, true)) {
            MinecraftForge.EVENT_BUS.register(new TickListener());
        }
        return Commands.literal("crashtest").requires(src -> src.hasPermission(OP_LEVEL))
                .then(Commands.literal("blockentity").requires(src -> src.hasPermission(OP_LEVEL))
                        .executes(c -> SmtCommand.guarded(c, CrashTestCommand::armBlockEntity)))
                .then(Commands.literal("entity").requires(src -> src.hasPermission(OP_LEVEL))
                        .executes(c -> SmtCommand.guarded(c, CrashTestCommand::armEntity)))
                .then(Commands.literal("freeze").requires(src -> src.hasPermission(OP_LEVEL))
                        .then(RequiredArgumentBuilder.<CommandSourceStack, Integer>argument("seconds",
                                        IntegerArgumentType.integer(1, MAX_FREEZE_SECONDS))
                                .requires(src -> src.hasPermission(OP_LEVEL))
                                .executes(c -> SmtCommand.guarded(c, CrashTestCommand::armFreeze))))
                .then(Commands.literal("oom").requires(src -> src.hasPermission(OP_LEVEL))
                        .executes(c -> SmtCommand.guarded(c, CrashTestCommand::armOom)));
    }

    private static int armBlockEntity(CommandContext<CommandSourceStack> ctx, Runtime rt) {
        blockEntityOnce.set(true);
        blockEntityArmed = true;
        SmtCommand.reply(ctx.getSource(), rt.texts().get("cmd.crashtest.blockentity"));
        return 1;
    }

    private static int armEntity(CommandContext<CommandSourceStack> ctx, Runtime rt) {
        entityOnce.set(true);
        entityArmed = true;
        SmtCommand.reply(ctx.getSource(), rt.texts().get("cmd.crashtest.entity"));
        return 1;
    }

    private static int armFreeze(CommandContext<CommandSourceStack> ctx, Runtime rt) {
        int secs = IntegerArgumentType.getInteger(ctx, "seconds");
        freezeSeconds.set(secs);
        SmtCommand.reply(ctx.getSource(), rt.texts().get("cmd.crashtest.freeze", secs));
        return 1;
    }

    private static int armOom(CommandContext<CommandSourceStack> ctx, Runtime rt) {
        oom.set(true);
        SmtCommand.reply(ctx.getSource(), rt.texts().get("cmd.crashtest.oom"));
        return 1;
    }

    /** From the block entity test mixin, inside vanilla's guarded block entity tick. Throws once when armed. */
    public static void blockEntityTick() {
        if (blockEntityOnce.compareAndSet(true, false)) {
            blockEntityArmed = false;
            throw new CrashTestException("blockentity");
        }
    }

    /** From the entity test mixin, inside vanilla's guarded entity tick. Throws once when armed. */
    public static void entityTick() {
        if (entityOnce.compareAndSet(true, false)) {
            entityArmed = false;
            throw new CrashTestException("entity");
        }
    }

    /** Runs the armed freeze or out-of-memory at the start of a server tick, on the server thread. */
    public static final class TickListener {
        @SubscribeEvent
        public void onServerTick(TickEvent.ServerTickEvent e) {
            if (e.phase != TickEvent.Phase.START) {
                return;
            }
            int secs = freezeSeconds.getAndSet(0);
            if (secs > 0) {
                try {
                    Thread.sleep(secs * 1000L);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            }
            if (oom.compareAndSet(true, false)) {
                List<long[]> hog = new ArrayList<>();
                while (hog.size() < Integer.MAX_VALUE) {
                    hog.add(new long[OOM_CHUNK_LONGS]);
                }
            }
        }
    }

    /** The test crash; its name says plainly that it was asked for. */
    public static final class CrashTestException extends RuntimeException {
        CrashTestException(String where) {
            super(Texts.loadDefault().get("cmd.crashtest.exception", where));
        }
    }
}
