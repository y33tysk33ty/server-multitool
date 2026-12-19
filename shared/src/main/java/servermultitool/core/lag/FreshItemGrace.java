package servermultitool.core.lag;

import java.util.Map;
import java.util.Optional;

/**
 * Fresh-item grace: a player who breaks a big chest spills thousands of items for a few
 * seconds while picking them up. When an automatic investigation's top suspect is dropped items or XP orbs and most of
 * them are fresh, the alert waits for one re-check instead of firing. Manual checks are never held back; they get a
 * note instead.
 *
 * <p>"Fresh" is the game's own age counter of the item or orb in ticks (it is saved with the entity, so it survives
 * chunk reloads, unlike {@code tickCount}): fresh means {@code 0 <= age < grace seconds * 20}. Negative ages are
 * the game's "never despawn" (-32768) and "extended lifetime" marks and count as not fresh. An extended-lifetime
 * item starts at -6000 and so does look fresh for a short while about 5 minutes after it dropped (rare; accepted).
 */
public final class FreshItemGrace {
    /** What to do with a finished investigation. */
    public enum Outcome {
        /** Send the alert as usual. */
        ALERT,
        /** Hold the alert back and run one re-check after the grace. */
        DEFER,
        /** A re-check found the server healthy or nothing to report: no alert, one log line. */
        QUIET
    }

    /** Dropped items and XP orbs counted around the top suspect: how many in all, how many of them fresh. */
    public record ItemAges(int fresh, int total) {
        public static final ItemAges NONE = new ItemAges(0, 0);

        /** More than half are fresh (exactly half is not). */
        public boolean mostlyFresh() {
            return total > 0 && fresh * 2L > total;
        }
    }

    private FreshItemGrace() {
    }

    /** True when an item or orb {@code ageTicks} old counts as fresh; never with a grace of 0. */
    public static boolean isFresh(int ageTicks, int graceSeconds) {
        return graceSeconds > 0 && ageTicks >= 0 && ageTicks < graceSeconds * 20;
    }

    /**
     * True when the suspect the alert leads with is dropped items or XP orbs: an item or orb line, or a chunk where
     * more than half of the measured cost is items and orbs.
     *
     * @param totals the investigation's measured time per subject ({@link TickTimings#totals()})
     */
    public static boolean itemsAreTop(Findings f, Map<Subject, Long> totals) {
        Optional<Suspect> top = LagReport.alertTop(f);
        if (top.isEmpty()) {
            return false;
        }
        Subject s = top.get().subject();
        return switch (s.kind()) {
            case ENTITY, ENTITY_TYPE -> isItemType(s.id());
            case CHUNK -> s.hasPosition() && mostlyItems(s, totals);
            default -> false;
        };
    }

    /**
     * The decision. Manual checks always alert. A re-check never defers again: it alerts (about whatever is on top,
     * items or not) when the server is still slow, and stays quiet otherwise. A first automatic run defers when items
     * are on top and mostly fresh (grace above 0).
     *
     * @param stillSlow only read for a re-check: {@link #stillSlow}
     */
    public static Outcome decide(LagTrigger.Reason reason, boolean recheck, boolean itemsTop, ItemAges ages,
                                 boolean stillSlow, LagSettings s) {
        if (reason == LagTrigger.Reason.MANUAL) {
            return Outcome.ALERT;
        }
        if (recheck) {
            return stillSlow ? Outcome.ALERT : Outcome.QUIET;
        }
        if (s.freshItemGraceSeconds() > 0 && itemsTop && ages.mostlyFresh()) {
            return Outcome.DEFER;
        }
        return Outcome.ALERT;
    }

    /**
     * At a re-check: the server is still slow when the condition that fired the first run still holds (sustained lag
     * for SUSTAINED, the trend rule for TREND), or the re-check's average tick was at least half the sustained
     * threshold.
     */
    public static boolean stillSlow(LagTrigger.Reason reason, TickHealth health, double avgMspt, LagSettings s) {
        double limit = LagLimits.of(s, health.rate()).sustainedMspt();
        if (avgMspt >= limit / 2.0) {
            return true;
        }
        return switch (reason) {
            case SUSTAINED -> health.sustainedOver(limit, s.sustainedSeconds());
            case TREND -> TrendDetector.detect(health.buckets(), s).isPresent();
            case MANUAL -> false;
        };
    }

    /** Whether a sent report and alert get the "most of these were dropped recently" note. */
    public static boolean showNote(int graceSeconds, boolean itemsTop, ItemAges ages) {
        return graceSeconds > 0 && itemsTop && ages.mostlyFresh();
    }

    private static boolean isItemType(String typeId) {
        return Category.ITEM_TYPE.equals(typeId) || Category.XP_ORB_TYPE.equals(typeId);
    }

    /** Counts the chunk's cost the way the ranker builds chunk groups: placed machines and entities in that chunk. */
    private static boolean mostlyItems(Subject chunk, Map<Subject, Long> totals) {
        int cx = chunk.x() >> 4;
        int cz = chunk.z() >> 4;
        long all = 0;
        long items = 0;
        for (Map.Entry<Subject, Long> e : totals.entrySet()) {
            Subject s = e.getKey();
            long nanos = e.getValue();
            if (nanos <= 0 || !s.hasPosition() || !s.dimension().equals(chunk.dimension())
                    || (s.x() >> 4) != cx || (s.z() >> 4) != cz) {
                continue;
            }
            switch (s.kind()) {
                case BLOCK_ENTITY, BLOCK_ENTITY_TYPE -> all += nanos;
                case ENTITY, ENTITY_TYPE -> {
                    all += nanos;
                    if (isItemType(s.id())) {
                        items += nanos;
                    }
                }
                default -> {
                }
            }
        }
        return all > 0 && items * 2 > all;
    }
}
