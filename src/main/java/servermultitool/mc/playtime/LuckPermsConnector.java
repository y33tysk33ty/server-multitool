package servermultitool.mc.playtime;

import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.model.group.Group;
import net.luckperms.api.model.user.User;
import net.luckperms.api.node.types.InheritanceNode;
import servermultitool.core.playtime.RankConnector;
import servermultitool.core.playtime.RankLabel;
import servermultitool.core.text.Texts;

/** Ranks as LuckPerms groups. Only {@link RankConnectors} creates this, and only when LuckPerms is loaded. */
final class LuckPermsConnector implements RankConnector {
    private final Texts texts;
    private final Consumer<String> warn;

    LuckPermsConnector(Texts texts, Consumer<String> warn) {
        this.texts = texts;
        this.warn = warn;
    }

    /** Asked for each time: it only exists while LuckPerms runs. */
    private static Optional<LuckPerms> api() {
        try {
            return Optional.of(LuckPermsProvider.get());
        } catch (IllegalStateException e) {
            return Optional.empty();
        }
    }

    private static Group group(LuckPerms lp, String rankId) {
        return lp.getGroupManager().getGroup(rankId.toLowerCase(Locale.ROOT)); // LuckPerms names are lower case
    }

    @Override
    public Result give(UUID player, String name, String rankId) {
        LuckPerms lp = api().orElse(null);
        User user = lp == null ? null : lp.getUserManager().getUser(player);
        if (user == null) {
            return Result.UNAVAILABLE;
        }
        Group group = group(lp, rankId);
        if (group == null) {
            return Result.MISSING_RANK;
        }
        if (!user.data().add(InheritanceNode.builder(group).build()).wasSuccessful()) {
            return Result.ALREADY_HAD;
        }
        // saved by LuckPerms on its own thread
        lp.getUserManager().saveUser(user).whenComplete((done, e) -> {
            if (e != null) {
                Throwable cause = e.getCause() == null ? e : e.getCause(); // futures wrap the real one
                warn.accept(texts.get("playtime.log.rankSaveFailed", rankId, cause.getClass().getSimpleName(), name));
            }
        });
        return Result.ADDED;
    }

    /** Groups inherited from another group count too. */
    @Override
    public Optional<Boolean> has(UUID player, String rankId) {
        User user = api().map(lp -> lp.getUserManager().getUser(player)).orElse(null);
        if (user == null) {
            return Optional.empty();
        }
        return Optional.of(user.getInheritedGroups(user.getQueryOptions()).stream()
                .anyMatch(g -> g.getName().equalsIgnoreCase(rankId)));
    }

    @Override
    public String label(String rankId) {
        Group group = api().map(lp -> group(lp, rankId)).orElse(null);
        if (group == null) {
            return rankId;
        }
        String display = group.getDisplayName();
        return RankLabel.of(display == null ? rankId : display, group.getCachedData().getMetaData().getPrefix());
    }

    @Override
    public String describe() {
        return "LuckPerms";
    }
}
