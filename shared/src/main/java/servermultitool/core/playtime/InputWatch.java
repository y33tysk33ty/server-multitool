package servermultitool.core.playtime;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Activity besides the camera that only a person gives: another hotbar slot, pressing or letting go of sneak, and
 * clicking another slot in a chest or machine than before. Held keys and an autoclicker on one slot change nothing.
 */
public final class InputWatch {
    private record Keys(int hotbarSlot, boolean sneaking) {
    }

    private final Map<UUID, Keys> keys = new HashMap<>();
    private final Map<UUID, Integer> clicked = new HashMap<>();

    /** True when the hotbar slot or sneaking differs from the last look. The first look only remembers. */
    public boolean changed(UUID id, int hotbarSlot, boolean sneaking) {
        Keys now = new Keys(hotbarSlot, sneaking);
        Keys before = keys.put(id, now);
        return before != null && !before.equals(now);
    }

    /** True when this is another slot than the one clicked before. */
    public boolean clicked(UUID id, int slot) {
        Integer before = clicked.put(id, slot);
        return before != null && before != slot;
    }

    public void forget(UUID id) {
        keys.remove(id);
        clicked.remove(id);
    }
}
