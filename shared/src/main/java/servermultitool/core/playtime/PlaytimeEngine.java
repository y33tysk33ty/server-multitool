package servermultitool.core.playtime;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import servermultitool.core.text.Texts;

/**
 * Counts active time, gives what players reached and pays them. Server thread only. A rank mod that fails never stops
 * the counting; each kind of problem is reported once until the settings change.
 */
public final class PlaytimeEngine {
    /** What the engine does to the game. */
    public interface Output {
        /** Runs a console command; 0 means the game reported that it failed. Must not throw. */
        int run(String command);

        void tell(UUID player, String text);

        void warn(String text);

        void info(String text);

        /** Something was given that must not be given again after a crash. */
        void saveSoon();
    }

    private final PlaytimeStore store;
    private final AfkTracker afk;
    private final Supplier<PlaytimeSettings> settings;
    private final Supplier<RankConnector> ranks;
    private final Texts texts;
    private final Output out;
    private final ActivityTracker tracker = new ActivityTracker();
    private final Set<UUID> seenThisRun = new HashSet<>();
    private final Set<String> warned = new HashSet<>();

    public PlaytimeEngine(PlaytimeStore store, AfkTracker afk, Supplier<PlaytimeSettings> settings,
                          Supplier<RankConnector> ranks, Texts texts, Output out) {
        this.store = store;
        this.afk = afk;
        this.settings = settings;
        this.ranks = ranks;
        this.texts = texts;
        this.out = out;
    }

    /** One second of one online player. */
    public void second(UUID player, String name) {
        PlaytimeSettings s = settings.get();
        PlayerRecord r = store.getOrCreate(player, name);
        long before = r.safeSeconds();
        tracker.tick(r, afk.state(player), s.removeIdleTimeBeforeAfk(), s.afkAfterSeconds());
        if (seenThisRun.add(player)) {
            restoreLostRanks(r);
        }
        for (Milestone m : MilestonePlanner.due(s.milestones(), r, r.safeSeconds())) {
            give(r, m);
        }
        pay(r, s.salary(), before);
    }

    /** The player left; their data stays. */
    public void leave(UUID player) {
        tracker.forget(player);
        afk.leave(player);
    }

    /** The settings or the rank mod changed, so problems may be reported again. */
    public void settingsChanged() {
        warned.clear();
    }

    /** The world was saved, and the rank mods' data with it. */
    public void worldSaved() {
        for (PlayerRecord r : store.all()) {
            if (!r.unsavedRanks().isEmpty()) {
                r.unsavedRanks().clear();
                out.saveSoon();
            }
        }
    }

    /**
     * FTB Ranks saves with the world, this data at once. After a crash it may not know a rank that is marked as given
     * here, so that one is added again, without its message and commands.
     */
    private void restoreLostRanks(PlayerRecord r) {
        RankConnector c = ranks.get();
        try {
            for (String rank : r.unsavedRanks()) {
                if (c.has(r.uuid(), rank).equals(Optional.of(false))
                        && c.give(r.uuid(), r.name(), rank) == RankConnector.Result.ADDED) {
                    out.info(texts.get("playtime.log.restoredRank", r.name(), rank));
                }
            }
        } catch (RuntimeException | LinkageError e) {
            rankModFailed(c, e);
        }
    }

    // ---------------------------------------------------------------- admin changes; none of them ever pays

    /** Sets the active time. All of it counts at once, and the progress to the next paycheck stays the same. */
    public void setTime(PlayerRecord r, long seconds) {
        long paidUpTo = r.salaryPaidUpTo();
        long progress = Math.max(0, r.safeSeconds() - paidUpTo);
        r.setSeconds(seconds);
        r.setUnconfirmedSeconds(0);
        if (paidUpTo >= 0) {
            r.setSalaryPaidUpTo(seconds - Math.min(progress, seconds));
        }
    }

    public void addTime(PlayerRecord r, long seconds) {
        r.addSeconds(seconds);
        if (r.salaryPaidUpTo() >= 0) {
            r.setSalaryPaidUpTo(r.salaryPaidUpTo() + seconds);
        }
    }

    /** Back to the start: no time, no milestones given. Ranks they have stay in the rank mod. */
    public void reset(PlayerRecord r) {
        setTime(r, 0);
        resetMilestones(r);
    }

    /** Forgets which milestones were given; the reached ones are given again the next time they play. */
    public void resetMilestones(PlayerRecord r) {
        r.givenRanks().clear();
        r.unsavedRanks().clear(); // so a crash never gives back a rank the admin took away after this
    }

    // ---------------------------------------------------------------- giving and paying

    private void give(PlayerRecord r, Milestone m) {
        if (m.hasRank()) {
            RankConnector c = ranks.get();
            RankConnector.Result result;
            try {
                result = c.give(r.uuid(), r.name(), m.rankId());
            } catch (RuntimeException | LinkageError e) {
                rankModFailed(c, e);
                return;
            }
            switch (result) {
                case MISSING_RANK -> {
                    warnOnce("missing:" + m.rankId(), "playtime.log.missingRank", m.rankId(), c.describe(),
                            TimeText.format(m.seconds()));
                    return;
                }
                case UNAVAILABLE -> {
                    if (c instanceof NoRankConnector) {
                        warnOnce("unavailable", "playtime.log.noRankMod", m.rankId());
                    } else {
                        warnOnce("unavailable", "playtime.log.ranksUnavailable", c.describe());
                    }
                    return;
                }
                case ALREADY_HAD -> {
                    given(r, m);
                    return;
                }
                case ADDED -> {
                    r.unsavedRanks().add(m.rankId());
                    out.info(texts.get("playtime.log.gaveRank", r.name(), m.rankId(),
                            TimeText.format(r.activeSeconds())));
                }
            }
        }
        given(r, m);
        if (!m.message().isBlank()) {
            out.tell(r.uuid(), ColorCodes.apply(m.message()));
        }
        for (String command : m.commands()) {
            run(CommandText.fill(command, r.name(), r.uuid(), m.rankId(), m.seconds()));
        }
    }

    private void given(PlayerRecord r, Milestone m) {
        r.givenRanks().add(m.key());
        out.saveSoon();
    }

    private void pay(PlayerRecord r, SalaryConfig salary, long before) {
        if (!salary.active()) {
            r.setSalaryPaidUpTo(-1); // no back pay for this time once it is switched on
            return;
        }
        SalaryPlanner.Step step = SalaryPlanner.step(before, r.safeSeconds(), r.activeSeconds(),
                r.salaryPaidUpTo(), salary.periodSeconds());
        r.setSalaryPaidUpTo(step.paidUpTo());
        if (step.paychecks() == 0) {
            return;
        }
        RankConnector c = ranks.get();
        Optional<SalaryPlanner.Pay> pay;
        try {
            pay = SalaryPlanner.amountFor(salary, rank -> c.has(r.uuid(), rank)
                    .orElseGet(() -> r.givenRanks().contains(rank)));
        } catch (RuntimeException | LinkageError e) {
            rankModFailed(c, e);
            return;
        }
        if (pay.isEmpty()) {
            return;
        }
        String rank = pay.get().rankId();
        String amount = SalaryPlanner.plain(pay.get().amount().multiply(BigDecimal.valueOf(step.paychecks())));
        out.saveSoon();
        boolean paid = run(CommandText.fill(salary.payCommand(), Map.of("player", r.name(),
                "uuid", r.uuid().toString(), "rank", rank, "amount", amount)));
        if (paid && !salary.message().isBlank()) {
            out.tell(r.uuid(), SalaryPlanner.message(salary.message(), amount, label(rank)));
        }
    }

    /** The rank as players see it, or its id when the rank mod can't say. */
    public String label(String rankId) {
        RankConnector c = ranks.get();
        try {
            return c.label(rankId);
        } catch (RuntimeException | LinkageError e) {
            rankModFailed(c, e);
            return rankId;
        }
    }

    private boolean run(String command) {
        if (out.run(command) != 0) {
            return true;
        }
        String name = command.split("\\s", 2)[0]; // never the rest: it could hold something private
        warnOnce("command:" + name, "playtime.log.commandFailed", name);
        return false;
    }

    private void rankModFailed(RankConnector c, Throwable e) {
        warnOnce("error", "playtime.log.ranksError", c.describe(), e.getClass().getSimpleName());
    }

    private void warnOnce(String kind, String text, Object... args) {
        if (warned.add(kind)) {
            out.warn(texts.get(text, args));
        }
    }
}
