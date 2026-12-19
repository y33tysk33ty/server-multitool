package servermultitool.mc;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.server.permission.PermissionAPI;
import net.neoforged.neoforge.server.permission.events.PermissionGatherEvent;
import net.neoforged.neoforge.server.permission.nodes.PermissionNode;
import net.neoforged.neoforge.server.permission.nodes.PermissionTypes;
import servermultitool.ServerMultiTool;

/** Permission nodes; without a permission mod they fall back to a vanilla op level from the settings. */
public final class SmtPermissions {
    private static volatile int fallbackOpLevel = 2;
    private static final Set<UUID> askedTooEarly = ConcurrentHashMap.newKeySet();

    public static final PermissionNode<Boolean> ALERTS_RECEIVE = node("alerts.receive");
    public static final PermissionNode<Boolean> FIX_APPLY = node("fix.apply");
    public static final PermissionNode<Boolean> REPORTS_VIEW = node("reports.view");
    public static final PermissionNode<Boolean> ADMIN = node("admin");
    public static final PermissionNode<Boolean> BLOCKLOG_LOOKUP = node("blocklog.lookup");
    /** Rolling back and undoing rollbacks; separate from lookups. */
    public static final PermissionNode<Boolean> BLOCKLOG_ROLLBACK = node("blocklog.rollback");
    /** Seeing and changing other players' active time. */
    public static final PermissionNode<Boolean> PLAYTIME_ADMIN = node("playtime.admin");

    private SmtPermissions() {
    }

    private static PermissionNode<Boolean> node(String name) {
        return new PermissionNode<>(ServerMultiTool.MOD_ID, name, PermissionTypes.BOOLEAN,
                (player, uuid, ctx) -> player != null && player.hasPermissions(fallbackOpLevel));
    }

    public static void setFallbackOpLevel(int level) {
        fallbackOpLevel = level;
    }

    public static void register(PermissionGatherEvent.Nodes event) {
        event.addNodes(ALERTS_RECEIVE, FIX_APPLY, REPORTS_VIEW, ADMIN, BLOCKLOG_LOOKUP, BLOCKLOG_ROLLBACK,
                PLAYTIME_ADMIN);
    }

    /**
     * What the permission mod says about that player; no while it cannot answer. LuckPerms loads a joining player only
     * after the game has sent them the commands, and throws until then: passed on, that would keep the player from
     * joining at all.
     */
    public static boolean allowed(ServerPlayer player, PermissionNode<Boolean> node) {
        try {
            return PermissionAPI.getPermission(player, node);
        } catch (RuntimeException | LinkageError e) {
            askedTooEarly.add(player.getUUID());
            return false;
        }
    }

    /** Runs after the permission mod's own listener: sends the commands again to a player it could not answer for. */
    public static void onLoggedIn(PlayerEvent.PlayerLoggedInEvent e) {
        if (askedTooEarly.remove(e.getEntity().getUUID()) && e.getEntity() instanceof ServerPlayer player) {
            player.server.getCommands().sendCommands(player);
        }
    }

    /** Console and command blocks are allowed; players use the permission API; other entities need the fallback op level. */
    public static boolean check(CommandSourceStack src, PermissionNode<Boolean> node) {
        if (src.getEntity() instanceof ServerPlayer player) {
            return allowed(player, node);
        }
        if (src.getEntity() == null) {
            return true;
        }
        return src.hasPermission(fallbackOpLevel);
    }
}
