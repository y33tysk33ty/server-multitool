package servermultitool.core.playtime;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import servermultitool.core.config.SectionReader;

/** Playtime settings, read from the root of {@code playtime.json}. Milestones are sorted, lowest time first. */
public record PlaytimeSettings(
        int afkAfterSeconds,
        boolean afkMessages,
        double cameraTurnDegrees,
        boolean removeIdleTimeBeforeAfk,
        int saveIntervalSeconds,
        Provider rankProvider,
        String giveRankCommand,
        List<Milestone> milestones,
        SalaryConfig salary) {

    /** What gives the ranks. */
    public enum Provider { AUTO, FTB_RANKS, LUCKPERMS, COMMANDS, NONE }

    public PlaytimeSettings {
        milestones = List.copyOf(milestones);
    }

    public static final PlaytimeSettings DEFAULTS = new PlaytimeSettings(300, true, 5, false, 300, Provider.AUTO, "",
            List.of(), new SalaryConfig(true, 900, "", "&aSalary: +${amount}", Map.of()));

    private static final String PLACEHOLDERS = "{player} = the player's name, {uuid} = their id, {rank} = the rank";

    public static PlaytimeSettings read(SectionReader r) {
        PlaytimeSettings d = DEFAULTS;
        int afkAfter = r.intKey("afkAfterSeconds", d.afkAfterSeconds, 30, 86_400, "30-86400",
                "Seconds without activity until a player is AFK. Time stops counting while they are. Activity is\n"
                        + "turning the camera, switching hotbar slots, sneaking, clicking around in a chest or machine,\n"
                        + "writing in chat or typing a command. Being moved by water, or a held or repeated mouse click,\n"
                        + "is not.");
        boolean messages = r.boolKey("afkMessages", d.afkMessages,
                "Tell everyone in chat when a player goes AFK and when they are back. Left to NeoEssentials when that\n"
                        + "does it already.");
        double degrees = r.doubleKey("cameraTurnDegrees", d.cameraTurnDegrees, 0.5, 90, "0.5-90",
                "How far (in degrees) a player must turn the camera for it to count as activity.");
        boolean removeIdle = r.boolKey("removeIdleTimeBeforeAfk", d.removeIdleTimeBeforeAfk,
                "Take the idle time before someone was marked AFK off their active time again. When this is off,\n"
                        + "that time counts once they are back.");
        int save = r.intKey("saveIntervalSeconds", d.saveIntervalSeconds, 10, 3600, "10-3600",
                "Seconds between saves. Time is also saved when a player leaves, gets a rank or is paid, and when\n"
                        + "the server stops.");
        Provider provider = provider(r, d.rankProvider);
        String give = r.stringKey("ranks.giveCommand", d.giveRankCommand,
                "The console command that gives a rank, for rank mods other than FTB Ranks and LuckPerms.\n"
                        + PLACEHOLDERS + ".\n"
                        + "Example: \"setrank {player} {rank}\"");
        r.sectionHelp("ranks", "Which mod gives the ranks.");
        List<Milestone> milestones = milestones(r);
        SalaryConfig salary = salary(r, d.salary);
        r.sectionHelp("salary", "Money for playing. Needs a money mod with a command that gives money.");
        return new PlaytimeSettings(afkAfter, messages, degrees, removeIdle, save, provider, give, milestones, salary);
    }

    private static Provider provider(SectionReader r, Provider def) {
        String text = r.stringKey("ranks.mod", "auto",
                "auto = FTB Ranks if it is installed, else LuckPerms, else giveCommand if it is set, else none.\n"
                        + "Allowed: auto, ftb_ranks, luckperms, commands, none.");
        try {
            return Provider.valueOf(text.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            r.warnKey("ranks.mod", "must be auto, ftb_ranks, luckperms, commands or none; using auto");
            return def;
        }
    }

    // ---------------------------------------------------------------- milestones

    private static List<Milestone> milestones(SectionReader r) {
        List<Map<String, Object>> entries = r.objectListKey("milestones",
                "What players get at which active time, once each. time is like 5m, 10h or 1h30m. rank is the\n"
                        + "rank's id in FTB Ranks, or the group's name in LuckPerms. message (shown to the player, &\n"
                        + "for colours) and commands (run by the console) can be left out; so can rank. In commands,\n"
                        + PLACEHOLDERS + ", {time} = the time.\n"
                        + "An entry without a rank is remembered by its time: change the time and everyone gets it again.\n"
                        + "Example: [{\"time\": \"10h\", \"rank\": \"member\", \"message\": \"&aYou are a member now!\",\n"
                        + "\"commands\": [\"give {player} minecraft:cake\"]}, {\"time\": \"50h\", \"rank\": \"veteran\"}]\n"
                        + "Default: [].");
        List<Milestone> out = new ArrayList<>();
        Set<String> keys = new HashSet<>();
        for (int i = 0; i < entries.size(); i++) {
            Map<String, Object> e = entries.get(i);
            if (e.isEmpty()) {
                continue; // not an object: the reader already warned, or nothing in it
            }
            try {
                Milestone m = milestone(e);
                if (!keys.add(m.key())) {
                    throw new IllegalArgumentException(m.hasRank() ? "gives a rank that an entry above already gives"
                            : "has the same time as an entry above, and neither has a rank");
                }
                out.add(m);
            } catch (IllegalArgumentException bad) {
                r.warnKey("milestones", "entry " + (i + 1) + " " + bad.getMessage() + "; skipping it");
            }
        }
        out.sort(Comparator.comparingLong(Milestone::seconds));
        return out;
    }

    private static Milestone milestone(Map<String, Object> e) {
        long seconds;
        try {
            seconds = TimeText.parseSeconds(text(e, "time"));
        } catch (IllegalArgumentException bad) {
            throw new IllegalArgumentException("needs a time like \"5m\", \"10h\" or \"1h30m\"");
        }
        Milestone m = new Milestone(seconds, text(e, "rank"), text(e, "message"), commands(e.get("commands")));
        if (!m.hasRank() && m.message().isBlank() && m.commands().isEmpty()) {
            throw new IllegalArgumentException("has no rank, message or commands");
        }
        return m;
    }

    private static String text(Map<String, Object> e, String key) {
        Object v = e.get(key);
        if (v == null) {
            return "";
        }
        if (v instanceof String s) {
            return s;
        }
        throw new IllegalArgumentException("needs text for " + key);
    }

    private static List<String> commands(Object v) {
        if (v == null) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        if (v instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof String s) {
                    if (!s.isBlank()) {
                        out.add(s);
                    }
                } else {
                    throw new IllegalArgumentException("needs commands as a list of text, like [\"say hi\"]");
                }
            }
            return out;
        }
        throw new IllegalArgumentException("needs commands as a list of text, like [\"say hi\"]");
    }

    // ---------------------------------------------------------------- salary

    private static SalaryConfig salary(SectionReader r, SalaryConfig d) {
        boolean enabled = r.boolKey("salary.enabled", d.enabled(),
                "Pay players for active time. Nothing is paid until payCommand is set too.");
        long period = d.periodSeconds();
        String every = r.stringKey("salary.every", TimeText.format(period),
                "Active time per paycheck, like 15m or 1h. At least 1m.");
        try {
            period = TimeText.parseSeconds(every);
            if (period < SalaryConfig.MIN_PERIOD) {
                r.warnKey("salary.every", "is too short; using 1m");
                period = SalaryConfig.MIN_PERIOD;
            }
        } catch (IllegalArgumentException e) {
            r.warnKey("salary.every", "must be a time like \"15m\" or \"1h\"; using " + TimeText.format(period));
        }
        String pay = r.stringKey("salary.payCommand", d.payCommand(),
                "The console command that pays a player. {amount} = the amount, " + PLACEHOLDERS + "\n"
                        + "the amount comes from.\n"
                        + "Example: \"eco give {player} {amount}\"");
        String message = r.stringKey("salary.message", d.message(),
                "Shown to the player at each paycheck, with {amount} and {rank}. Leave empty for none.");
        Map<String, BigDecimal> amounts = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : r.objectKey("salary.amounts",
                "The amount per paycheck for each rank. A player with several ranks gets the highest one.\n"
                        + "Example: {\"member\": 10, \"veteran\": 25}\n"
                        + "Default: {}.").entrySet()) {
            BigDecimal amount = amount(e.getValue());
            if (amount == null) {
                r.warnKey("salary.amounts", "has no usable amount for \"" + e.getKey()
                        + "\" (it must be a number, 0 or more); skipping it");
            } else {
                amounts.put(e.getKey(), amount);
            }
        }
        return new SalaryConfig(enabled, period, pay, message, amounts);
    }

    private static BigDecimal amount(Object v) {
        if (!(v instanceof Number n) || !Double.isFinite(n.doubleValue()) || n.doubleValue() < 0) {
            return null;
        }
        return new BigDecimal(String.valueOf(n));
    }
}
