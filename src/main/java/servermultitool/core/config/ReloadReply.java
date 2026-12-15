package servermultitool.core.config;

import java.util.ArrayList;
import java.util.List;
import servermultitool.core.text.Texts;

/** The chat reply to {@code /smt reload}: done, or one line per file that could not be read (names only). */
public final class ReloadReply {
    private ReloadReply() {
    }

    public static List<String> lines(Texts t, List<String> unreadableFiles) {
        List<String> out = new ArrayList<>();
        if (unreadableFiles.isEmpty()) {
            out.add(t.get("cmd.reload.done"));
        }
        for (String file : unreadableFiles) {
            out.add(t.get("cmd.reload.unreadable", file));
        }
        out.add(t.get("cmd.reload.restartNote"));
        return out;
    }
}
