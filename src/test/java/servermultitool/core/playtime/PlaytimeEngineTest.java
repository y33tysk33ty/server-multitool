package servermultitool.core.playtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import servermultitool.core.playtime.AfkTracker.Kind;
import servermultitool.core.playtime.PlaytimeSettings.Provider;
import servermultitool.core.text.Texts;

class PlaytimeEngineTest {
    private static final long H = 3600;

    /** A rank mod that knows some ranks and who has them. */
    private static final class Ranks implements RankConnector {
        final Set<String> known = new HashSet<>(List.of("player", "vip"));
        final Set<String> held = new HashSet<>();
        boolean canTell = true;
        Error error;
        RuntimeException exception;
        int gives;

        private void fail() {
            if (error != null) throw error;
            if (exception != null) throw exception;
        }

        @Override public Result give(UUID player, String name, String rankId) {
            gives++;
            fail();
            if (!known.contains(rankId)) return Result.MISSING_RANK;
            return held.add(rankId) ? Result.ADDED : Result.ALREADY_HAD;
        }

        @Override public Optional<Boolean> has(UUID player, String rankId) {
            fail();
            return canTell ? Optional.of(held.contains(rankId)) : Optional.empty();
        }

        @Override public String label(String rankId) { return "[" + rankId + "]"; }

        @Override public String describe() { return "test ranks"; }
    }

    private static final class Out implements PlaytimeEngine.Output {
        final List<String> commands = new ArrayList<>();
        final List<String> told = new ArrayList<>();
        final List<String> warnings = new ArrayList<>();
        int saves;
        int result = 1;

        @Override public int run(String command) { commands.add(command); return result; }
        @Override public void tell(UUID player, String text) { told.add(text); }
        @Override public void warn(String text) { warnings.add(text); }
        @Override public void info(String text) { }
        @Override public void saveSoon() { saves++; }
    }

    @TempDir Path dir;
    private final UUID id = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private long now = 1_000_000;
    private final AfkTracker afk = new AfkTracker(() -> now);
    private final Ranks ranks = new Ranks();
    private final Out out = new Out();
    private PlaytimeSettings settings;
    private PlaytimeStore store;
    private PlaytimeEngine engine;
    private PlayerRecord r;

    @BeforeEach
    void setUp() {
        settings = with(List.of(), salary(true, "player", "10"));
        store = PlaytimeStore.load(dir.resolve("p.json"), w -> { });
        engine = new PlaytimeEngine(store, afk, () -> settings, () -> ranks, Texts.loadDefault(), out);
        r = store.getOrCreate(id, "Alice");
        ranks.held.add("player");
        afk.join(id);
    }

    private static SalaryConfig salary(boolean on, String... ranksAndAmounts) {
        Map<String, BigDecimal> m = new LinkedHashMap<>();
        for (int i = 0; i < ranksAndAmounts.length; i += 2) {
            m.put(ranksAndAmounts[i], new BigDecimal(ranksAndAmounts[i + 1]));
        }
        return new SalaryConfig(on, 900, "eco give {player} {amount}", "&a+{amount} for {rank}", m);
    }

    private static PlaytimeSettings with(List<Milestone> milestones, SalaryConfig salary) {
        return new PlaytimeSettings(300, true, 5, false, 300, Provider.AUTO, "", milestones, salary);
    }

    private static Milestone rank(long seconds, String rank) {
        return new Milestone(seconds, rank, "", List.of());
    }

    /** Seconds online without doing anything. */
    private void idle(long seconds) {
        for (long i = 0; i < seconds; i++) {
            now += 1000;
            afk.tick(id, settings.afkAfterSeconds());
            engine.second(id, "Alice");
        }
    }

    /** Seconds online, turning the camera all the time. */
    private void play(long seconds) {
        for (long i = 0; i < seconds; i++) {
            afk.activity(id, Kind.CAMERA);
            idle(1);
        }
    }

    @Test
    void aPaycheckEveryPeriod() {
        play(1); // starts the pay clock
        play(899);
        assertEquals(List.of(), out.commands);
        play(1);
        assertEquals(List.of("eco give Alice 10"), out.commands);
        assertEquals(List.of("§a+10 for [player]"), out.told);
        play(900);
        assertEquals(2, out.commands.size());
    }

    @Test
    void settingTimeNeverPays() {
        play(601); // 10 minutes into the pay period
        for (long hours : new long[] {200, 210, 500, 1}) {
            engine.setTime(r, hours * H);
            play(1);
        }
        assertEquals(List.of(), out.commands);
        play(295);
        assertEquals(List.of(), out.commands);
        play(1);
        assertEquals(1, out.commands.size(), "still 10 minutes in afterwards, so paid after 5 more");
        play(899);
        assertEquals(1, out.commands.size());
    }

    @Test
    void setTimeBelowTheProgressStartsFromTheNewTime() {
        play(601);
        engine.setTime(r, 0);
        assertEquals(0, r.activeSeconds());
        play(899);
        assertEquals(0, out.commands.size());
        play(1);
        assertEquals(1, out.commands.size());
    }

    @Test
    void addAndResetNeverPay() {
        play(601);
        engine.addTime(r, 100 * H);
        play(1);
        assertEquals(601 + 100 * H + 1, r.activeSeconds());
        assertEquals(0, out.commands.size());
        play(298);
        assertEquals(0, out.commands.size());
        play(1);
        assertEquals(1, out.commands.size());
        engine.reset(r);
        play(899);
        assertEquals(1, out.commands.size());
    }

    @Test
    void addKeepsIdleTimeHeldBack() {
        idle(200);
        engine.addTime(r, H);
        assertEquals(H, r.safeSeconds());
        assertEquals(H + 200, r.activeSeconds());
    }

    @Test
    void settingTimeOfflineNeverPaysAtNextJoin() {
        play(601);
        engine.leave(id);
        engine.setTime(r, 300 * H);
        afk.join(id);
        play(299);
        assertEquals(0, out.commands.size());
        play(1);
        assertEquals(1, out.commands.size());
    }

    @Test
    void settingTimeBeforeTheClockStartedGivesNoBackPay() {
        engine.setTime(r, 300 * H);
        assertEquals(-1, r.salaryPaidUpTo());
        play(1);
        assertEquals(0, out.commands.size());
    }

    @Test
    void salaryOffAndOnAgainPaysNothingForTheGap() {
        play(601);
        settings = with(List.of(), salary(false, "player", "10"));
        play(5 * H);
        settings = with(List.of(), salary(true, "player", "10"));
        play(900);
        assertEquals(0, out.commands.size());
        play(1);
        assertEquals(1, out.commands.size());
    }

    @Test
    void shorterPeriodPaysNoBackPay() {
        play(801);
        settings = with(List.of(), new SalaryConfig(true, 60, "pay {player}", "", Map.of("player", BigDecimal.TEN)));
        play(10);
        assertEquals(0, out.commands.size());
        play(60);
        assertEquals(1, out.commands.size());
    }

    @Test
    void payingAsksForASaveAtOnce() {
        play(900);
        assertEquals(0, out.saves);
        play(1);
        assertEquals(1, out.saves);
        settings = with(List.of(rank(902, "vip")), salary(true, "player", "10"));
        play(1);
        assertEquals(2, out.saves, "a rank too");
        play(1);
        assertEquals(2, out.saves);
    }

    @Test
    void afkTimeEarnsNothing() {
        settings = with(List.of(rank(500, "vip")), salary(true, "player", "10"));
        play(400);
        afk.toggle(id); // /afk
        idle(5 * H);
        assertEquals(400, r.activeSeconds());
        assertEquals(0, out.commands.size());
        play(1);
        idle(5 * H); // the timer marks them 300 seconds after the last camera turn
        assertEquals(699, r.activeSeconds(), "the idle time before the timer is counted");
        assertFalse(ranks.held.contains("vip"), "but earns nothing while they are away");
        play(1);
        assertTrue(ranks.held.contains("vip"));
    }

    @Test
    void standingStillHoldsRanksBackUntilActivity() {
        settings = with(List.of(rank(300, "vip")), salary(true, "player", "10"));
        for (int i = 0; i < 20; i++) { // joins, stands still and leaves, over and over
            idle(400);
            engine.leave(id);
            afk.join(id);
        }
        assertEquals(300, r.activeSeconds(), "never more than one idle spell");
        assertFalse(ranks.held.contains("vip"));
        assertEquals(0, out.commands.size());
        play(1);
        assertEquals(301, r.safeSeconds());
        assertEquals(0, out.commands.size());
    }

    @Test
    void highestAmountAmongRanksIsPaid() {
        settings = with(List.of(), salary(true, "player", "10", "vip", "25.50", "owner", "99"));
        ranks.held.add("vip");
        play(901);
        assertEquals(List.of("eco give Alice 25.5"), out.commands);
        ranks.canTell = false; // commands only: the ranks given here are used
        r.givenRanks().add("player");
        play(900);
        assertEquals("eco give Alice 10", out.commands.get(1));
    }

    @Test
    void noRankWithAnAmountPaysNothing() {
        ranks.held.clear();
        play(2000);
        assertEquals(List.of(), out.commands);
        assertEquals(List.of(), out.told);
    }

    @Test
    void milestoneIsGivenOnceEvenIfTheRankIsRemoved() {
        settings = with(List.of(new Milestone(60, "vip", "&6Well done", List.of("/say {player} {uuid} {rank} {time}"))),
                salary(false));
        play(60);
        assertEquals(List.of("§6Well done"), out.told);
        assertEquals(List.of("say Alice " + id + " vip 1m"), out.commands);
        ranks.held.remove("vip");
        play(60);
        assertFalse(ranks.held.contains("vip"));
        assertEquals(1, out.commands.size());
        engine.resetMilestones(r);
        play(1);
        assertTrue(ranks.held.contains("vip"));
    }

    @Test
    void someoneWhoAlreadyHasTheRankGetsNoMessageOrCommands() {
        settings = with(List.of(new Milestone(60, "player", "Hi", List.of("say hi"))), salary(false));
        play(120);
        assertEquals(List.of(), out.told);
        assertEquals(List.of(), out.commands);
        assertTrue(r.givenRanks().contains("player"));
    }

    @Test
    void milestoneWithoutARankNeedsNoRankMod() {
        settings = with(List.of(new Milestone(60, "", "Hi", List.of("say hi"))), salary(false));
        ranks.exception = new IllegalStateException("broken");
        play(120);
        assertEquals(List.of("Hi"), out.told);
        assertEquals(List.of("say hi"), out.commands);
        assertEquals(0, ranks.gives);
    }

    @Test
    void missingRankWarnsOnceAndIsGivenLater() {
        settings = with(List.of(rank(60, "new_rank")), salary(false));
        play(63);
        assertEquals(1, out.warnings.size(), out.warnings.toString());
        assertTrue(out.warnings.get(0).contains("new_rank"));
        assertFalse(r.givenRanks().contains("new_rank"));
        ranks.known.add("new_rank");
        play(1);
        assertTrue(ranks.held.contains("new_rank"));
        assertTrue(r.givenRanks().contains("new_rank"));
    }

    @Test
    void settingsChangeLetsWarningsShowAgain() {
        settings = with(List.of(rank(60, "new_rank")), salary(false));
        play(63);
        engine.settingsChanged();
        play(3);
        assertEquals(2, out.warnings.size(), out.warnings.toString());
    }

    @Test
    void failingConnectorNeverStopsCounting() {
        settings = with(List.of(rank(60, "vip")), salary(true, "player", "10"));
        ranks.error = new NoSuchMethodError("changed in an update");
        play(1000);
        assertEquals(1000, r.activeSeconds());
        assertEquals(1, out.warnings.size(), out.warnings.toString());
        ranks.error = null;
        ranks.exception = new IllegalStateException("broken");
        play(1000);
        assertEquals(2000, r.activeSeconds());
        assertEquals(1, out.warnings.size(), out.warnings.toString());
        assertFalse(r.givenRanks().contains("vip"));
    }

    @Test
    void failedPayCommandWarnsOnce() {
        out.result = 0;
        play(901);
        assertEquals(1, out.commands.size(), "not tried again for the same paycheck");
        assertEquals(List.of(), out.told);
        play(900);
        assertEquals(2, out.commands.size());
        assertEquals(1, out.warnings.size(), out.warnings.toString());
        assertTrue(out.warnings.get(0).contains("eco"), out.warnings.get(0));
        assertFalse(out.warnings.get(0).contains("Alice"), out.warnings.get(0));
    }

    @Test
    void failedMilestoneCommandWarnsWithItsNameOnly() {
        settings = with(List.of(new Milestone(60, "", "", List.of("login Alice secret"))), salary(false));
        out.result = 0;
        play(61);
        assertEquals(1, out.warnings.size());
        assertTrue(out.warnings.get(0).contains("login"));
        assertFalse(out.warnings.get(0).contains("secret"));
    }

    @Test
    void resetClearsTimeAndMilestones() {
        settings = with(List.of(rank(60, "vip")), salary(false));
        play(100);
        engine.reset(r);
        assertEquals(0, r.activeSeconds());
        assertEquals(Set.of(), r.givenRanks());
        play(59);
        assertEquals(1, ranks.gives);
        play(1);
        assertEquals(2, ranks.gives);
    }

    @Test
    void idleTimeFromBeforeTheSalaryWasSwitchedOnPaysNothing() {
        settings = with(List.of(), salary(false, "player", "10"));
        idle(290);
        settings = with(List.of(), new SalaryConfig(true, 60, "pay {player}", "", Map.of("player", BigDecimal.TEN)));
        idle(1);
        play(59);
        assertEquals(0, out.commands.size());
        play(2);
        assertEquals(1, out.commands.size());
    }

    /** A new engine on the same data, as after a restart. */
    private void restart() {
        engine.leave(id);
        engine = new PlaytimeEngine(store, afk, () -> settings, () -> ranks, Texts.loadDefault(), out);
        afk.join(id);
    }

    @Test
    void rankTheRankModLostInACrashIsQuietlyAddedAgain() {
        settings = with(List.of(new Milestone(60, "vip", "Hi", List.of("say hi"))), salary(false));
        play(60);
        ranks.held.remove("vip"); // the server died before the rank mod saved
        restart();
        play(1);
        assertTrue(ranks.held.contains("vip"));
        assertEquals(1, out.told.size());
        assertEquals(1, out.commands.size());
    }

    @Test
    void rankRemovedAfterAWorldSaveStaysRemoved() {
        settings = with(List.of(rank(60, "vip")), salary(false));
        play(60);
        engine.worldSaved();
        ranks.held.remove("vip");
        restart();
        play(5);
        assertFalse(ranks.held.contains("vip"));
    }

    @Test
    void rankRemovedWhileTheServerRunsStaysRemoved() {
        settings = with(List.of(rank(60, "vip")), salary(false));
        play(60);
        ranks.held.remove("vip");
        play(5);
        engine.leave(id);
        afk.join(id);
        play(5);
        assertFalse(ranks.held.contains("vip"));
    }

    @Test
    void ranksGivenByCommandAreNeverRepeatedAfterACrash() {
        settings = with(List.of(rank(60, "vip")), salary(false));
        ranks.canTell = false;
        play(60);
        restart();
        play(5);
        assertEquals(1, ranks.gives);
    }

    @Test
    void resetForgetsRanksWaitingForAWorldSave() {
        settings = with(List.of(rank(60, "vip")), salary(false));
        play(60);
        engine.reset(r);
        ranks.held.remove("vip"); // the admin took it away
        restart();
        play(5);
        assertFalse(ranks.held.contains("vip"));
        assertTrue(r.unsavedRanks().isEmpty());
    }

    @Test
    void withoutARankModTheWarningSaysWhatIsMissing() {
        settings = with(List.of(new Milestone(60, "vip", "Hi", List.of())), salary(false));
        engine = new PlaytimeEngine(store, afk, () -> settings, () -> new NoRankConnector(Texts.loadDefault()),
                Texts.loadDefault(), out);
        play(61);
        assertEquals(1, out.warnings.size(), out.warnings.toString());
        assertTrue(out.warnings.get(0).contains("FTB Ranks") && out.warnings.get(0).contains("giveCommand"),
                out.warnings.get(0));
    }

    @Test
    void anAmpersandThatIsNoColourCodeStays() {
        settings = with(List.of(new Milestone(60, "", "&aTom & Jerry &&", List.of())), salary(false));
        play(60);
        assertEquals(List.of("\u00a7aTom & Jerry &&"), out.told);
    }
}
