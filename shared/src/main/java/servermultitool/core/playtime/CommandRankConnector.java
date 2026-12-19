package servermultitool.core.playtime;

import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.ToIntFunction;
import servermultitool.core.text.Texts;

/** Gives ranks with a console command. It can't see ranks, so a command that failed is reported but not repeated. */
public final class CommandRankConnector implements RankConnector {
    private final String template;
    private final ToIntFunction<String> run;
    private final Consumer<String> warn;
    private final Texts texts;

    /** {@code run} runs a console command and returns 0 when the game reported that it failed. */
    public CommandRankConnector(String template, ToIntFunction<String> run, Consumer<String> warn, Texts texts) {
        this.template = template;
        this.run = run;
        this.warn = warn;
        this.texts = texts;
    }

    @Override
    public Result give(UUID player, String name, String rankId) {
        String command = CommandText.fill(template, name, player, rankId, 0);
        if (run.applyAsInt(command) == 0) {
            warn.accept(texts.get("playtime.log.giveCommandFailed", command.split("\\s", 2)[0], rankId, name));
        }
        return Result.ADDED;
    }

    @Override
    public Optional<Boolean> has(UUID player, String rankId) {
        return Optional.empty();
    }

    @Override
    public String label(String rankId) {
        return rankId;
    }

    @Override
    public String describe() {
        return texts.get("playtime.ranks.commands");
    }
}
