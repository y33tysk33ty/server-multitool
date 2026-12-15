package servermultitool.core.crash;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import servermultitool.core.crash.StartupVerdict.Kind;

class StartupVerdictTest {
    private static Optional<CrashNote> note(String kind) {
        return Optional.of(new CrashNote(1, kind,
                new ModGuess("m", CrashConfidence.LIKELY, List.of(), List.of()),
                Optional.empty(), Optional.empty(), false));
    }

    private static final Optional<CrashNote> NONE = Optional.empty();

    @Test
    void cleanWhenNoMarker() {
        assertEquals(Kind.CLEAN, StartupVerdict.decide(false, NONE, NONE, false, false));
    }

    @Test
    void crashNoteAndVanillaReportCountOnce() {
        assertEquals(Kind.CRASH, StartupVerdict.decide(true, note("CRASH"), NONE, true, true));
        assertEquals(Kind.CRASH, StartupVerdict.decide(true, note("CRASH"), NONE, false, false));
        assertEquals(Kind.CRASH, StartupVerdict.decide(true, NONE, NONE, true, false));
        assertEquals(Kind.CRASH, StartupVerdict.decide(true, note("CRASH"), note("FREEZE"), true, false));
    }

    @Test
    void freezeKilled() {
        assertEquals(Kind.FREEZE_KILLED, StartupVerdict.decide(true, NONE, note("FREEZE"), false, true));
    }

    @Test
    void hardKillWithSigns() {
        assertEquals(Kind.HARD_KILL_SIGNS, StartupVerdict.decide(true, NONE, NONE, false, true));
    }

    @Test
    void hardKillQuiet() {
        assertEquals(Kind.HARD_KILL_QUIET, StartupVerdict.decide(true, NONE, NONE, false, false));
    }
}
