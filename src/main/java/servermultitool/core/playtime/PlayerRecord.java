package servermultitool.core.playtime;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

/** One player's saved data: last known name, active seconds, and the milestone ranks already given. */
public final class PlayerRecord {
    private final UUID uuid;
    private final Runnable onChange;
    private final RankSet givenRanks = new RankSet();
    private final RankSet unsavedRanks = new RankSet();
    private String name;
    private long activeSeconds;
    private long unconfirmedSeconds;
    private long nameOrder;
    private long salaryPaidUpTo = -1;

    PlayerRecord(UUID uuid, String name, Runnable onChange) {
        this.uuid = uuid;
        this.name = name == null ? "" : name;
        this.onChange = onChange;
    }

    public UUID uuid() { return uuid; }

    public String name() { return name; }

    public void setName(String name) {
        if (name != null && !name.equals(this.name)) {
            this.name = name;
            onChange.run();
        }
    }

    /** When this record got its current name, relative to the others (higher = more recent). */
    public long nameOrder() { return nameOrder; }

    void setNameOrder(long order) {
        if (order != nameOrder) {
            nameOrder = order;
            onChange.run();
        }
    }

    public long activeSeconds() { return activeSeconds; }

    /** Adds (or with a negative delta, removes) seconds; never goes below zero. */
    public void addSeconds(long delta) {
        setSeconds(activeSeconds + delta);
    }

    public void setSeconds(long seconds) {
        long v = Math.max(0, seconds);
        if (v != activeSeconds) {
            activeSeconds = v;
            onChange.run();
        }
    }

    /**
     * Counted seconds since the player's last seen activity: they may turn out to be AFK time,
     * so they don't count toward milestones yet. Saved, so logging out or a restart can't confirm them.
     */
    public long unconfirmedSeconds() { return unconfirmedSeconds; }

    public void setUnconfirmedSeconds(long seconds) {
        long v = Math.max(0, seconds);
        if (v != unconfirmedSeconds) {
            unconfirmedSeconds = v;
            onChange.run();
        }
    }

    /** Active seconds that count toward ranks and pay: all but the held-back ones. */
    public long safeSeconds() { return Math.max(0, activeSeconds - unconfirmedSeconds); }

    /** Active seconds already turned into paychecks; -1 until the salary clock starts (no back pay). */
    public long salaryPaidUpTo() { return salaryPaidUpTo; }

    public void setSalaryPaidUpTo(long seconds) {
        if (seconds != salaryPaidUpTo) {
            salaryPaidUpTo = seconds;
            onChange.run();
        }
    }

    /** Milestone rank ids already given, in the order they were given. Changes mark the store dirty. */
    public Set<String> givenRanks() { return givenRanks; }

    /** Ranks given since the last world save: a rank mod that saves with the world loses them in a crash. */
    public Set<String> unsavedRanks() { return unsavedRanks; }

    private final class RankSet extends LinkedHashSet<String> {
        @Override public boolean add(String s) { boolean c = super.add(s); if (c) onChange.run(); return c; }
        @Override public boolean remove(Object o) { boolean c = super.remove(o); if (c) onChange.run(); return c; }
        @Override public boolean addAll(Collection<? extends String> c) { boolean r = false; for (String s : c) r |= add(s); return r; }
        @Override public void clear() { if (!isEmpty()) { super.clear(); onChange.run(); } }
    }
}
