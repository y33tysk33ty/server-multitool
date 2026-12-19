package servermultitool.core.blocklog;

import java.util.Set;

/** Decides which kills are worth logging. Players, named, tamed/owned mobs and villagers always are. */
public final class KillPolicy {
    private final Set<String> extraIds;
    private final Set<String> extraTags;

    public KillPolicy(Set<String> extraIds, Set<String> extraTags) {
        this.extraIds = Set.copyOf(extraIds);
        this.extraTags = Set.copyOf(extraTags);
    }

    public boolean recordKill(
            String victimTypeId,
            Set<String> victimTags,
            boolean isPlayer,
            boolean named,
            boolean tamedOrOwned,
            boolean villager) {
        if (isPlayer || named || tamedOrOwned || villager || extraIds.contains(victimTypeId)) {
            return true;
        }
        for (String tag : victimTags) {
            if (extraTags.contains(tag)) {
                return true;
            }
        }
        return false;
    }
}
