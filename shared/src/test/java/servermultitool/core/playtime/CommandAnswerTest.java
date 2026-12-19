package servermultitool.core.playtime;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class CommandAnswerTest {
    private final CommandAnswer answer = new CommandAnswer();

    @Test
    void aReportedResultCounts() {
        answer.result(true, 3);
        assertEquals(3, answer.value());
    }

    @Test
    void aReportedFailureIsZero() {
        answer.result(false, 5);
        assertEquals(0, answer.value());
    }

    @Test
    void aFunctionThatReportsNothingWorked() {
        assertEquals(1, answer.value());
    }

    @Test
    void anErrorLineWithoutAResultIsAFailure() {
        answer.errorLine();
        assertEquals(0, answer.value());
    }

    @Test
    void anErrorLineInsideACommandThatWorkedDoesNotCount() {
        answer.errorLine();
        answer.result(true, 2);
        assertEquals(2, answer.value());
    }
}
