package servermultitool.core.lag.fix;

import java.util.Set;

/** What the protection rules need to know about one entity, gathered by the Minecraft side. */
public record EntityFacts(String typeId, Set<String> typeTags, boolean player, boolean named, boolean tamedOrOwned,
                          boolean leashed, boolean hasPassengersOrVehicle, boolean boss) {
    public EntityFacts {
        typeTags = Set.copyOf(typeTags);
    }
}
