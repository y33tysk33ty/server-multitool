package servermultitool.core.lag;

import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Tick time per subject collected during one investigation. Server thread only. Holds at most {@code maxSubjects}
 * distinct subjects; past that, a new block entity or entity is folded into a bucket ({@code BLOCK_ENTITY_TYPE} or
 * {@code ENTITY_TYPE}) of everything of its type in the same 16x16x16 area, placed in the middle of that area. There is
 * room for {@code maxSubjects} of those buckets; past that, one bucket per type with no place takes the rest.
 */
public final class TickTimings {
    public static final int DEFAULT_MAX_SUBJECTS = 50_000;

    private final int maxSubjects;
    private final Map<Subject, long[]> totals = new HashMap<>();
    private final Set<Subject.Kind> seen = EnumSet.noneOf(Subject.Kind.class);
    private Set<Subject.Kind> hooksKnownWorking = EnumSet.noneOf(Subject.Kind.class);
    private long tickEventNanos;
    private boolean overflowed;

    public TickTimings() {
        this(DEFAULT_MAX_SUBJECTS);
    }

    public TickTimings(int maxSubjects) {
        if (maxSubjects < 1) {
            throw new IllegalArgumentException("maxSubjects must be at least 1");
        }
        this.maxSubjects = maxSubjects;
    }

    public void add(Subject s, long nanos) {
        slot(s)[0] += nanos;
    }

    /**
     * The accumulator for {@code s} (one-element array of nanos), created or folded exactly as {@link #add} would.
     * Lets the tick hooks look a subject up once and then add to {@code slot[0]} directly on later ticks, with no
     * lookup or allocation per tick. Server thread only, and only for this investigation's timings.
     */
    public long[] slot(Subject s) {
        seen.add(s.kind());
        long[] slot = totals.get(s);
        if (slot == null) {
            Subject key = s;
            if (totals.size() >= maxSubjects) {
                overflowed = true;
                key = foldedByArea(s);
                slot = totals.get(key);
                if (slot == null && totals.size() >= 2L * maxSubjects) {
                    key = folded(s);
                    slot = totals.get(key);
                }
            }
            if (slot == null) {
                // the last buckets may go past both caps: at most one per type, so they stay bounded by the registry
                slot = new long[1];
                totals.put(key, slot);
            }
        }
        return slot;
    }

    private static Subject folded(Subject s) {
        return new Subject(foldedKind(s), s.id(), s.modId(), "", 0, 0, 0);
    }

    private static Subject foldedByArea(Subject s) {
        if (!s.hasPosition()) {
            return folded(s);
        }
        return new Subject(foldedKind(s), s.id(), s.modId(), s.dimension(), areaMiddle(s.x()), areaMiddle(s.y()),
                areaMiddle(s.z()));
    }

    private static int areaMiddle(int block) {
        return (block >> 4) * 16 + 8;
    }

    private static Subject.Kind foldedKind(Subject s) {
        return switch (s.kind()) {
            case ENTITY -> Subject.Kind.ENTITY_TYPE;
            case BLOCK_ENTITY -> Subject.Kind.BLOCK_ENTITY_TYPE;
            default -> s.kind();
        };
    }

    public void addTickEventNanos(long nanos) {
        seen.add(Subject.Kind.MOD_HANDLER);
        tickEventNanos += nanos;
    }

    public void markSeen(Subject.Kind k) {
        seen.add(k);
    }

    public Map<Subject, Long> totals() {
        Map<Subject, Long> copy = new HashMap<>(totals.size() * 2);
        totals.forEach((k, v) -> copy.put(k, v[0]));
        return Collections.unmodifiableMap(copy);
    }

    public long tickEventNanos() {
        return tickEventNanos;
    }

    /**
     * Kinds whose hook is known to have reported before this run (in an earlier investigation since start-up). The
     * hooks only fire for something that ticks, so a kind that is unseen in a run is "not ticking" when its hook is
     * known to work and "unconfirmed" when it has never been seen to fire.
     */
    public void setHooksKnownWorking(Set<Subject.Kind> kinds) {
        hooksKnownWorking = kinds.isEmpty() ? EnumSet.noneOf(Subject.Kind.class) : EnumSet.copyOf(kinds);
    }

    /** The kinds that reported during this run. */
    public Set<Subject.Kind> seenKinds() {
        return seen.isEmpty() ? Set.of() : Collections.unmodifiableSet(EnumSet.copyOf(seen));
    }

    /** The hooked kinds (block entities, entities, mod tick handlers) that never reported during this run. */
    public Set<Subject.Kind> unseenKinds() {
        Set<Subject.Kind> unseen = EnumSet.of(Subject.Kind.BLOCK_ENTITY, Subject.Kind.ENTITY,
                Subject.Kind.MOD_HANDLER);
        unseen.removeAll(seen);
        return Collections.unmodifiableSet(unseen);
    }

    /**
     * Hooks that are surely missing: tick events fire on every tick, so a run with none had no hook. (Machines and
     * mobs fire only while they tick, so they can't be told from "nothing ticked" this way.)
     */
    public Set<Subject.Kind> hooksMissing() {
        return seen.contains(Subject.Kind.MOD_HANDLER) ? Set.of() : Set.of(Subject.Kind.MOD_HANDLER);
    }

    /** Unseen machines/mobs whose hook has fired in an earlier run: nothing of that kind was ticking. */
    public Set<Subject.Kind> notTickingKinds() {
        return tickingKindsUnseen(true);
    }

    /** Unseen machines/mobs whose hook has never been seen to fire: either nothing ticked or the hook is missing. */
    public Set<Subject.Kind> unconfirmedKinds() {
        return tickingKindsUnseen(false);
    }

    private Set<Subject.Kind> tickingKindsUnseen(boolean hookKnown) {
        Set<Subject.Kind> out = EnumSet.noneOf(Subject.Kind.class);
        for (Subject.Kind k : EnumSet.of(Subject.Kind.BLOCK_ENTITY, Subject.Kind.ENTITY)) {
            if (!seen.contains(k) && hooksKnownWorking.contains(k) == hookKnown) {
                out.add(k);
            }
        }
        return Collections.unmodifiableSet(out);
    }

    /** True when there were more things than the cap, so some were only timed together with others of their type. */
    public boolean overflowed() {
        return overflowed;
    }
}
