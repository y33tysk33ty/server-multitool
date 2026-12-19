package servermultitool.core.playtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import servermultitool.core.text.Texts;

class NeoEssentialsAfkTest {
    /** The part of NeoEssentials 1.0.8's AfkManager that is used, with the same names and behaviour. */
    public static class AfkManager {
        static AfkManager instance;
        final Map<UUID, String> afk = new HashMap<>();
        final List<String> calls = new ArrayList<>();
        private boolean broadcastAfkMessages = true;
        private boolean broadcastReturnMessages = false;
        boolean movement;
        boolean interactions;
        boolean tracking = true;
        boolean fails;

        public static AfkManager getInstance() {
            return instance;
        }

        public void updateActivity(UUID id) {
            if (fails) {
                throw new IllegalStateException("changed");
            }
            calls.add("active");
            afk.remove(id);
        }

        public boolean isAfk(UUID id) {
            return afk.containsKey(id);
        }

        public void setAfkStatus(UUID id, boolean gone, String reason) {
            calls.add("set " + gone + " " + reason);
            if (gone) {
                afk.put(id, String.valueOf(reason));
            } else {
                afk.remove(id);
            }
        }

        public boolean isEnableActivityTracking() {
            return tracking;
        }

        public boolean isTrackMovement() {
            return movement;
        }

        public boolean isTrackInteractions() {
            return interactions;
        }
    }

    /** A later version without the methods. */
    public static class Other {
    }

    private final List<String> log = new ArrayList<>();
    private final Texts texts = Texts.loadDefault();
    private final UUID id = UUID.randomUUID();
    private final AfkManager theirs = new AfkManager();
    private OtherAfk link;

    @BeforeEach
    void connect() {
        AfkManager.instance = theirs;
        link = NeoEssentialsAfk.connect(AfkManager.class, texts, log::add);
    }

    @Test
    void passesOnActivityAndWhoIsAfk() {
        link.gone(id, true);
        assertTrue(link.isAfk(id));
        link.active(id);
        assertFalse(link.isAfk(id));
        link.gone(id, false);
        assertEquals(List.of("set true Inactive", "active", "set true null"), theirs.calls);
        assertTrue(log.isEmpty());
    }

    @Test
    void neverMarksSomeoneTwiceSoTheirMessageIsNotRepeated() {
        theirs.afk.put(id, "lunch");
        link.gone(id, true);
        assertTrue(theirs.calls.isEmpty());
        assertEquals("lunch", theirs.afk.get(id));
    }

    @Test
    void knowsWhichMessagesNeoEssentialsSends() {
        assertTrue(link.announces(true));
        assertFalse(link.announces(false));
    }

    @Test
    void warnsAboutSettingsThatLetMachinesCountAsActivity() {
        link.checkSettings();
        assertTrue(log.isEmpty());
        theirs.movement = true;
        theirs.interactions = true;
        link.checkSettings();
        assertEquals(2, log.size());
        assertTrue(log.get(0).contains("trackMovement"), log.get(0));
        assertTrue(log.get(1).contains("trackInteractions"), log.get(1));
        theirs.tracking = false;
        log.clear();
        link.checkSettings();
        assertTrue(log.isEmpty());
    }

    @Test
    void aProblemIsReportedOnceAndEndsTheLink() {
        theirs.fails = true;
        link.active(id);
        link.active(id);
        assertEquals(1, log.size());
        theirs.afk.put(id, "x");
        assertFalse(link.isAfk(id));
        assertFalse(link.announces(true), "so Server MultiTool tells everyone itself");
    }

    @Test
    void anUnknownVersionGivesNoLinkAndOneWarning() {
        assertEquals(OtherAfk.NONE, NeoEssentialsAfk.connect(Other.class, texts, log::add));
        assertEquals(1, log.size());
    }
}
