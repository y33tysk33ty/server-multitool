package servermultitool.core.playtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import servermultitool.core.playtime.SalaryPlanner.Pay;
import servermultitool.core.playtime.SalaryPlanner.Step;

class SalaryPlannerTest {
    static final long P = 900;

    @Test void firstSightStartsTheClockWithoutBackPay() {
        assertEquals(new Step(500_000, 0), SalaryPlanner.step(499_999, 500_000, 500_000, -1, P));
    }

    @Test void noPayBeforeAFullPeriod() {
        assertEquals(new Step(1000, 0), SalaryPlanner.step(1898, 1899, 1899, 1000, P));
    }

    @Test void onePaycheckPerPeriod() {
        assertEquals(new Step(1900, 1), SalaryPlanner.step(1899, 1900, 1900, 1000, P));
    }

    @Test void heldBackTimeReleasedAtOncePaysEveryPeriodInIt() {
        // 100 s into the period, then 2000 held-back seconds are confirmed: 2100 s = 2 periods and 300 s
        assertEquals(new Step(2800, 2), SalaryPlanner.step(1100, 3100, 3100, 1000, P));
    }

    @Test void progressOfAWholePeriodOrMoreWasNeverEarnedHere() {
        // the period was shortened, or the old mod's file has a clock that stood still: no back pay
        assertEquals(new Step(1000 + 36_000, 0), SalaryPlanner.step(37_100, 37_101, 37_101, 1000, P));
    }

    @Test void clockAheadOfTheTimeStartsAgain() {
        assertEquals(new Step(201, 0), SalaryPlanner.step(200, 201, 201, 5000, P));
    }

    static SalaryConfig config() {
        Map<String, BigDecimal> m = new LinkedHashMap<>();
        m.put("player", new BigDecimal("10"));
        m.put("adventurer", new BigDecimal("25"));
        m.put("vip", new BigDecimal("25"));
        m.put("zero", BigDecimal.ZERO);
        return new SalaryConfig(true, P, "pay", "&aSalary: +${amount}", m);
    }

    @Test void highestAmountAmongTheirRanks() {
        assertEquals(Optional.of(new Pay("adventurer", new BigDecimal("25"))),
                SalaryPlanner.amountFor(config(), Set.of("player", "adventurer", "owner")::contains));
    }

    @Test void tieGoesToTheRankListedFirst() {
        assertEquals("adventurer",
                SalaryPlanner.amountFor(config(), Set.of("vip", "adventurer")::contains).orElseThrow().rankId());
    }

    @Test void noSalaryRankMeansNoPay() {
        assertTrue(SalaryPlanner.amountFor(config(), Set.of("member", "owner")::contains).isEmpty());
        assertTrue(SalaryPlanner.amountFor(config(), Set.of("zero")::contains).isEmpty());
    }

    @Test void amountsArePlainNumbers() {
        assertEquals("10", SalaryPlanner.plain(new BigDecimal("10.00")));
        assertEquals("12.5", SalaryPlanner.plain(new BigDecimal("12.50")));
        assertEquals("1000", SalaryPlanner.plain(new BigDecimal("1E+3")));
    }

    @Test void messageFillsAmountAndRank() {
        assertEquals("§aSalary: +$10", SalaryPlanner.message("&aSalary: +${amount}", "10", "Player"));
        assertEquals("+12.5 for §6R&D", SalaryPlanner.message("+{amount} for {rank}", "12.5", "§6R&D"));
    }

    @Test void clockStartsAfterHeldBackTime() {
        // 290 idle seconds are held back when the salary is switched on; confirming them later earns nothing
        assertEquals(new Step(290, 0), SalaryPlanner.step(0, 0, 290, -1, 60));
        assertEquals(new Step(290, 0), SalaryPlanner.step(0, 291, 291, 290, 60));
        assertEquals(new Step(350, 1), SalaryPlanner.step(349, 350, 350, 290, 60));
    }

    @Test void onlyColourCodesBecomeColours() {
        assertEquals("\u00a7a+5 for Tom & Jerry \u00a7lbold &z",
                SalaryPlanner.message("&a+{amount} for {rank} &lbold &z", "5", "Tom & Jerry"));
    }
}
