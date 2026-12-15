package servermultitool.core.playtime;

import java.util.Optional;
import servermultitool.core.playtime.PlaytimeSettings.Provider;

/** Which of the installed rank mods to use. */
public final class ProviderChoice {
    private ProviderChoice() {
    }

    /** Never {@code AUTO}. The warning is a text key, set when the wanted one can't be used. */
    public record Choice(Provider use, Optional<String> warningKey) {
    }

    public static Choice pick(Provider wanted, boolean ftbRanks, boolean luckPerms, boolean hasCommand) {
        return switch (wanted) {
            case AUTO -> new Choice(ftbRanks ? Provider.FTB_RANKS : luckPerms ? Provider.LUCKPERMS
                    : hasCommand ? Provider.COMMANDS : Provider.NONE, Optional.empty());
            case FTB_RANKS -> wanted(wanted, ftbRanks, "playtime.log.noFtbRanks");
            case LUCKPERMS -> wanted(wanted, luckPerms, "playtime.log.noLuckPerms");
            case COMMANDS -> wanted(wanted, hasCommand, "playtime.log.noGiveCommand");
            case NONE -> new Choice(Provider.NONE, Optional.empty());
        };
    }

    private static Choice wanted(Provider p, boolean there, String warningKey) {
        return there ? new Choice(p, Optional.empty()) : new Choice(Provider.NONE, Optional.of(warningKey));
    }
}
