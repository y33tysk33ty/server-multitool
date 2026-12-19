package servermultitool.core.playtime;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;
import servermultitool.core.text.Texts;

/** Builds the replies of {@code /activetime}. */
public final class PlaytimeText {
    private final Texts texts;

    public PlaytimeText(Texts texts) {
        this.texts = texts;
    }

    /** Active time and what comes next. {@code label} turns a rank's id into what players see. */
    public String time(PlayerRecord r, List<Milestone> milestones, UnaryOperator<String> label) {
        String time = texts.get("playtime.time", TimeText.format(r.activeSeconds()));
        if (milestones.isEmpty()) {
            return time;
        }
        Optional<Milestone> next = milestones.stream().filter(m -> m.seconds() > r.activeSeconds()).findFirst();
        return time + " " + next.map(m -> texts.get("playtime.next", TimeText.format(m.seconds()),
                        TimeText.format(m.seconds() - r.activeSeconds()),
                        m.hasRank() ? label.apply(m.rankId()) : texts.get("playtime.next.reward")))
                .orElseGet(() -> texts.get("playtime.allReached"));
    }

    public List<String> top(List<PlayerRecord> top) {
        if (top.isEmpty()) {
            return List.of(texts.get("playtime.top.none"));
        }
        List<String> lines = new ArrayList<>();
        lines.add(texts.get("playtime.top.header"));
        for (int i = 0; i < top.size(); i++) {
            lines.add(texts.get("playtime.top.line", i + 1, top.get(i).name(),
                    TimeText.format(top.get(i).activeSeconds())));
        }
        return lines;
    }

    public String reset(PlayerRecord r, String rankMod) {
        return texts.get("playtime.reset", r.name(), rankMod);
    }

    public List<String> status(PlaytimeSettings s, String rankMod) {
        SalaryConfig salary = s.salary();
        String pay = salary.active()
                ? texts.get("playtime.status.salaryOn", TimeText.format(salary.periodSeconds()), salary.amounts().size())
                : texts.get(salary.enabled() ? "playtime.status.salaryNoCommand" : "playtime.status.salaryOff");
        return List.of(texts.get("playtime.status.ranks", rankMod, s.milestones().size()),
                texts.get("playtime.status.afk", TimeText.format(s.afkAfterSeconds())), pay);
    }
}
