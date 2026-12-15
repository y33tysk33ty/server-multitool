package servermultitool.mc.playtime;

import dev.ftb.mods.ftbranks.api.FTBRanksAPI;
import dev.ftb.mods.ftbranks.api.Rank;
import dev.ftb.mods.ftbranks.api.RankManager;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import servermultitool.core.playtime.RankConnector;
import servermultitool.core.playtime.RankLabel;

/** Ranks through FTB Ranks. Only {@link RankConnectors} creates this, and only when FTB Ranks is loaded. */
final class FtbRanksConnector implements RankConnector {
    private static final String NAME_FORMAT = "ftbranks.name_format";

    private final MinecraftServer server;

    FtbRanksConnector(MinecraftServer server) {
        this.server = server;
    }

    @Override
    public Result give(UUID player, String name, String rankId) {
        RankManager manager = FTBRanksAPI.manager();
        ServerPlayer p = server.getPlayerList().getPlayer(player);
        if (manager == null || p == null) {
            return Result.UNAVAILABLE;
        }
        Optional<Rank> rank = manager.getRank(rankId);
        if (rank.isEmpty()) {
            return Result.MISSING_RANK;
        }
        if (rank.get().isAdded(p)) {
            return Result.ALREADY_HAD;
        }
        rank.get().add(p.getGameProfile());
        return Result.ADDED;
    }

    /** Added to the player, or theirs by the rank's own condition (such as a default rank everyone has). */
    @Override
    public Optional<Boolean> has(UUID player, String rankId) {
        RankManager manager = FTBRanksAPI.manager();
        ServerPlayer p = server.getPlayerList().getPlayer(player);
        if (manager == null || p == null) {
            return Optional.empty();
        }
        return Optional.of(manager.getRank(rankId).filter(r -> r.isAdded(p) || r.isActive(p)).isPresent());
    }

    @Override
    public String label(String rankId) {
        RankManager manager = FTBRanksAPI.manager();
        Optional<Rank> rank = manager == null ? Optional.empty() : manager.getRank(rankId);
        return rank.map(r -> RankLabel.of(r.getName(), r.getPermission(NAME_FORMAT).asString().orElse(null)))
                .orElse(rankId);
    }

    @Override
    public String describe() {
        return "FTB Ranks";
    }
}
