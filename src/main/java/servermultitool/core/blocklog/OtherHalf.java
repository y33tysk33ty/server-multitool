package servermultitool.core.blocklog;

import java.util.Optional;

/**
 * The other half of a two-block block (door, tall plant, bed), worked out from one half's state string.
 * Breaking such a block records only the half that was hit, so a rollback puts back the other half too.
 * Two-block halves are {@code half=lower|upper} (the other one is right above or below) and bed parts
 * {@code part=foot|head} (the head lies one block in the {@code facing} direction from the foot). The other
 * half's state is the same string with that one value swapped.
 */
public record OtherHalf(Position pos, String state) {

    /** The other half of a block in that state at that spot; empty for a one-block block. */
    public static Optional<OtherHalf> of(Position pos, String state) {
        int open = state.indexOf('[');
        int close = state.indexOf(']', open + 1);
        if (open < 0 || close < 0) {
            return Optional.empty();
        }
        String[] props = state.substring(open + 1, close).split(",");
        String half = null;
        String part = null;
        String facing = null;
        for (String prop : props) {
            int eq = prop.indexOf('=');
            if (eq < 0) {
                continue;
            }
            String k = prop.substring(0, eq);
            String v = prop.substring(eq + 1);
            switch (k) {
                case "half" -> half = v;
                case "part" -> part = v;
                case "facing" -> facing = v;
                default -> { }
            }
        }
        if ("lower".equals(half)) {
            return Optional.of(swap(pos, 0, 1, 0, state, props, open, close, "half", "upper"));
        }
        if ("upper".equals(half)) {
            return Optional.of(swap(pos, 0, -1, 0, state, props, open, close, "half", "lower"));
        }
        if (("foot".equals(part) || "head".equals(part)) && facing != null) {
            int dx = 0;
            int dz = 0;
            switch (facing) {
                case "north" -> dz = -1;
                case "south" -> dz = 1;
                case "west" -> dx = -1;
                case "east" -> dx = 1;
                default -> {
                    return Optional.empty();
                }
            }
            boolean foot = "foot".equals(part);
            int sign = foot ? 1 : -1;
            return Optional.of(swap(pos, dx * sign, 0, dz * sign, state, props, open, close, "part",
                    foot ? "head" : "foot"));
        }
        return Optional.empty();
    }

    private static OtherHalf swap(Position pos, int dx, int dy, int dz, String state, String[] props, int open,
            int close, String key, String value) {
        StringBuilder sb = new StringBuilder(state.substring(0, open + 1));
        for (int i = 0; i < props.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(props[i].startsWith(key + "=") ? key + "=" + value : props[i]);
        }
        sb.append(state.substring(close));
        return new OtherHalf(new Position(pos.world(), pos.x() + dx, pos.y() + dy, pos.z() + dz), sb.toString());
    }
}
