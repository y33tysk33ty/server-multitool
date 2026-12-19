package servermultitool.core.lag.fix;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Entities that fixes must never remove. Built-in rules plus configured ids and {@code #tags}. */
public final class ProtectionRules {
    private static final Set<String> BUILT_IN_IDS = Set.of(
            "minecraft:armor_stand", "minecraft:item_frame", "minecraft:glow_item_frame",
            "minecraft:ender_dragon", "minecraft:wither");
    private static final String BOSS_TAG = "forge:bosses";

    private final Set<String> ids = new HashSet<>(BUILT_IN_IDS);
    private final Set<String> tags = new HashSet<>(Set.of(BOSS_TAG));

    public ProtectionRules(List<String> configured) {
        for (String entry : configured) {
            String e = entry.trim();
            if (e.startsWith("#")) {
                tags.add(e.substring(1));
            } else if (!e.isEmpty()) {
                ids.add(e);
            }
        }
    }

    public boolean isProtected(EntityFacts f) {
        if (f.player() || f.named() || f.tamedOrOwned() || f.leashed() || f.hasPassengersOrVehicle() || f.boss()) {
            return true;
        }
        if (ids.contains(f.typeId())) {
            return true;
        }
        for (String tag : f.typeTags()) {
            if (tags.contains(tag)) {
                return true;
            }
        }
        return false;
    }
}
