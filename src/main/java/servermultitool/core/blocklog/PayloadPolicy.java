package servermultitool.core.blocklog;

import java.util.Optional;

/** Decides whether a record's saved contents or item details are kept (spec §5.2, §5.3). */
public final class PayloadPolicy {
    private PayloadPolicy() {
    }

    /**
     * The compressed payload, or a zero-length array ("had contents, not kept") when it is larger than
     * {@code maxKB} kilobytes (the per-block cap).
     */
    public static byte[] capped(byte[] data, int maxKB) {
        return data.length > maxKB * 1024L ? new byte[0] : data;
    }

    /**
     * True when the payload is kept: always for {@link PayloadRule#ALWAYS}; for
     * {@link PayloadRule#IF_NOT_OWNER} only when nobody known placed the block, or someone other
     * than the actor did; never for {@link PayloadRule#NONE}.
     *
     * @param actorKey the key of who broke the block or used the container
     * @param placerKey the key of the newest placer of that block there, if Block Log knows one
     */
    public static boolean keep(PayloadRule rule, String actorKey, Optional<String> placerKey) {
        return switch (rule) {
            case ALWAYS -> true;
            case IF_NOT_OWNER -> placerKey.map(p -> !p.equals(actorKey)).orElse(true);
            case NONE -> false;
        };
    }
}
