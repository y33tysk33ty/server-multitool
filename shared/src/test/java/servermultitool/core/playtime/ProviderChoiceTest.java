package servermultitool.core.playtime;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Optional;
import org.junit.jupiter.api.Test;
import servermultitool.core.playtime.PlaytimeSettings.Provider;
import servermultitool.core.playtime.ProviderChoice.Choice;

class ProviderChoiceTest {
    private static Choice use(Provider p) {
        return new Choice(p, Optional.empty());
    }

    @Test
    void autoPrefersFtbThenLuckPermsThenCommandsThenNone() {
        assertEquals(use(Provider.FTB_RANKS), ProviderChoice.pick(Provider.AUTO, true, true, true));
        assertEquals(use(Provider.LUCKPERMS), ProviderChoice.pick(Provider.AUTO, false, true, true));
        assertEquals(use(Provider.COMMANDS), ProviderChoice.pick(Provider.AUTO, false, false, true));
        assertEquals(use(Provider.NONE), ProviderChoice.pick(Provider.AUTO, false, false, false));
    }

    @Test
    void wantedModIsUsedEvenIfAutoWouldPickAnother() {
        assertEquals(use(Provider.LUCKPERMS), ProviderChoice.pick(Provider.LUCKPERMS, true, true, true));
        assertEquals(use(Provider.COMMANDS), ProviderChoice.pick(Provider.COMMANDS, true, true, true));
        assertEquals(use(Provider.NONE), ProviderChoice.pick(Provider.NONE, true, true, true));
    }

    @Test
    void wantedModThatIsMissingGivesNoneAndAWarning() {
        assertEquals(new Choice(Provider.NONE, Optional.of("playtime.log.noFtbRanks")),
                ProviderChoice.pick(Provider.FTB_RANKS, false, true, true));
        assertEquals(new Choice(Provider.NONE, Optional.of("playtime.log.noLuckPerms")),
                ProviderChoice.pick(Provider.LUCKPERMS, true, false, true));
        assertEquals(new Choice(Provider.NONE, Optional.of("playtime.log.noGiveCommand")),
                ProviderChoice.pick(Provider.COMMANDS, true, true, false));
    }
}
