package servermultitool.mc.playtime;

import java.util.function.Consumer;
import java.util.function.ToIntFunction;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.fml.ModList;
import servermultitool.core.playtime.CommandRankConnector;
import servermultitool.core.playtime.NoRankConnector;
import servermultitool.core.playtime.PlaytimeSettings;
import servermultitool.core.playtime.ProviderChoice;
import servermultitool.core.playtime.RankConnector;
import servermultitool.core.text.Texts;

/** Picks the rank connector. The only class that names the ones for other mods, so they load only with their mod. */
final class RankConnectors {
    private RankConnectors() {
    }

    static RankConnector create(MinecraftServer server, PlaytimeSettings s, ToIntFunction<String> run, Texts texts,
                                Consumer<String> warn) {
        ModList mods = ModList.get();
        ProviderChoice.Choice choice = ProviderChoice.pick(s.rankProvider(), mods.isLoaded("ftbranks"),
                mods.isLoaded("luckperms"), !s.giveRankCommand().isBlank());
        choice.warningKey().ifPresent(key -> warn.accept(texts.get(key)));
        try {
            return switch (choice.use()) {
                case FTB_RANKS -> new FtbRanksConnector(server);
                case LUCKPERMS -> new LuckPermsConnector(texts, warn);
                case COMMANDS -> new CommandRankConnector(s.giveRankCommand(), run, warn, texts);
                case AUTO, NONE -> new NoRankConnector(texts);
            };
        } catch (RuntimeException | LinkageError e) {
            warn.accept(texts.get("playtime.log.connectorFailed", choice.use(), e.getClass().getSimpleName()));
            return new NoRankConnector(texts);
        }
    }
}
