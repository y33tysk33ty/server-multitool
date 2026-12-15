package servermultitool.core.playtime;

import java.util.Optional;
import java.util.UUID;
import servermultitool.core.text.Texts;

/** No rank mod and no command: ranks wait until there is one. */
public final class NoRankConnector implements RankConnector {
    private final Texts texts;

    public NoRankConnector(Texts texts) {
        this.texts = texts;
    }

    @Override
    public Result give(UUID player, String name, String rankId) {
        return Result.UNAVAILABLE;
    }

    @Override
    public Optional<Boolean> has(UUID player, String rankId) {
        return Optional.empty();
    }

    @Override
    public String label(String rankId) {
        return rankId;
    }

    @Override
    public String describe() {
        return texts.get("playtime.ranks.none");
    }
}
