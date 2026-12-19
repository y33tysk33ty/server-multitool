package servermultitool.core.module;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import servermultitool.core.config.SmtSettings;

class ModuleManagerTest {
    private final List<String> logs = new ArrayList<>();
    private final List<String> events = new ArrayList<>();

    private class Fake implements SmtModule {
        private final String id;
        private final boolean failStart;
        private final boolean failStop;
        private boolean failReload;

        Fake(String id, boolean failStart, boolean failStop) {
            this.id = id;
            this.failStart = failStart;
            this.failStop = failStop;
        }

        @Override
        public String id() {
            return id;
        }

        @Override
        public void start(ModuleContext ctx) throws Exception {
            events.add("start " + id);
            if (failStart) {
                throw new Exception("boom " + id);
            }
        }

        @Override
        public void onSettingsReloaded(SmtSettings s) {
            events.add("reload " + id);
            if (failReload) {
                throw new IllegalStateException("boom");
            }
        }

        @Override
        public void stop() {
            events.add("stop " + id);
            if (failStop) {
                throw new IllegalStateException("stop boom " + id);
            }
        }
    }

    private SmtSettings settings(Map<String, Boolean> enabled) {
        SmtSettings d = SmtSettings.defaults(enabled.keySet());
        return new SmtSettings(d.fallbackOpLevel(), d.dedupeCooldown(), d.channels(), d.serverName(), d.webhooks(),
                d.defaultWebhook(), d.activityWindow(), d.activityMaxEntries(), d.positionSampleTicks(),
                d.areaRadiusBlocks(), d.reportsMaxCount(), d.reportsMaxAge(), enabled, Map.of(), d.discordMessages());
    }

    private ModuleContext ctx(SmtSettings s) {
        return new ModuleContext(null, null, null, null, null, null, () -> s, logs::add);
    }

    @Test
    void disabledModuleNotStarted() {
        ModuleManager m = new ModuleManager(List.of(new Fake("a", false, false), new Fake("b", false, false)), logs::add);
        SmtSettings s = settings(Map.of("a", false, "b", true));
        m.startAll(s, ctx(s));
        assertEquals(List.of("start b"), events);
        assertEquals(ModuleState.DISABLED, m.states().get("a"));
        assertEquals(ModuleState.RUNNING, m.states().get("b"));
        assertEquals(Set.of("a", "b"), m.ids());
        m.stopAll();
        assertEquals(List.of("start b", "stop b"), events);
    }

    @Test
    void failingModuleIsolated() {
        ModuleManager m = new ModuleManager(List.of(new Fake("a", true, false), new Fake("b", false, false)), logs::add);
        SmtSettings s = settings(Map.of("a", true, "b", true));
        m.startAll(s, ctx(s));
        assertEquals(ModuleState.FAILED, m.states().get("a"));
        assertEquals(ModuleState.RUNNING, m.states().get("b"));
        assertEquals(Optional.of("boom a"), m.failureReason("a"));
        assertEquals(Optional.empty(), m.failureReason("b"));
        assertTrue(logs.stream().anyMatch(l -> l.contains("boom a")), logs.toString());
        m.stopAll();
        assertFalse(events.contains("stop a"));
        assertTrue(events.contains("stop b"));
    }

    @Test
    void statesKeepInsertionOrder() {
        ModuleManager m = new ModuleManager(List.of(new Fake("z", false, false), new Fake("a", false, false),
                new Fake("m", false, false)), logs::add);
        SmtSettings s = settings(Map.of("z", true, "a", true, "m", true));
        m.startAll(s, ctx(s));
        assertEquals(List.of("z", "a", "m"), new ArrayList<>(m.states().keySet()));
    }

    @Test
    void stopAllSurvivesThrowingStop() {
        ModuleManager m = new ModuleManager(List.of(new Fake("a", false, true), new Fake("b", false, false)), logs::add);
        SmtSettings s = settings(Map.of("a", true, "b", true));
        m.startAll(s, ctx(s));
        m.stopAll();
        assertTrue(events.contains("stop a"));
        assertTrue(events.contains("stop b"));
        assertTrue(logs.stream().anyMatch(l -> l.contains("stop boom a")), logs.toString());
    }

    @Test
    void duplicateIdsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> new ModuleManager(List.of(new Fake("a", false, false), new Fake("a", false, false)), logs::add));
    }

    @Test
    void reloadAllCallsRunningModulesOnly() {
        ModuleManager m = new ModuleManager(List.of(new Fake("run", false, false), new Fake("off", false, false),
                new Fake("bad", true, false)), logs::add);
        SmtSettings s = settings(Map.of("run", true, "off", false, "bad", true));
        m.startAll(s, ctx(s));
        events.clear();
        m.reloadAll(s);
        assertEquals(List.of("reload run"), events);
    }

    @Test
    void reloadFailureIsIsolated() {
        Fake a = new Fake("a", false, false);
        a.failReload = true;
        ModuleManager m = new ModuleManager(List.of(a, new Fake("b", false, false)), logs::add);
        SmtSettings s = settings(Map.of("a", true, "b", true));
        m.startAll(s, ctx(s));
        events.clear();
        logs.clear();
        m.reloadAll(s);
        assertEquals(List.of("reload a", "reload b"), events);
        assertEquals(List.of("module a failed to apply new settings: boom"), logs);
        assertEquals(ModuleState.RUNNING, m.states().get("a"));
        assertEquals(ModuleState.RUNNING, m.states().get("b"));
    }

    @Test
    void settingsParsersListsOnlyModulesWithOne() {
        SmtModule withParser = new Fake("p", false, false) {
            @Override
            public Optional<ModuleSettingsParser<?>> settingsParser() {
                return Optional.of(r -> 1);
            }
        };
        ModuleManager m = new ModuleManager(List.of(new Fake("a", false, false), withParser), logs::add);
        assertEquals(List.of("p"), new ArrayList<>(m.settingsParsers().keySet()));
    }

    /** A module that starts threads in onServerAboutToStart, optionally failing there. */
    private class Early extends Fake {
        private final boolean failEarly;

        Early(String id, boolean failEarly, boolean failStart) {
            super(id, failStart, false);
            this.failEarly = failEarly;
        }

        @Override
        public void onServerAboutToStart(ModuleContext ctx) throws Exception {
            events.add("early " + id());
            if (failEarly) {
                throw new Exception("early boom " + id());
            }
        }
    }

    @Test
    void moduleThatOnlyRanAboutToStartIsStopped() {
        ModuleManager m = new ModuleManager(List.of(new Early("a", false, false)), logs::add);
        SmtSettings s = settings(Map.of("a", true));
        m.aboutToStartAll(s, ctx(s));
        m.stopAll(); // the server stopped before ServerStartingEvent
        assertEquals(List.of("early a", "stop a"), events);
    }

    @Test
    void moduleThatFailedInAboutToStartIsStillStopped() {
        ModuleManager m = new ModuleManager(List.of(new Early("a", true, false)), logs::add);
        SmtSettings s = settings(Map.of("a", true));
        m.aboutToStartAll(s, ctx(s));
        m.startAll(s, ctx(s));
        m.stopAll();
        assertEquals(List.of("early a", "stop a"), events);
        assertEquals(ModuleState.FAILED, m.states().get("a"));
    }

    @Test
    void preparedModuleThatFailedToStartIsStoppedOnce() {
        ModuleManager m = new ModuleManager(List.of(new Early("a", false, true)), logs::add);
        SmtSettings s = settings(Map.of("a", true));
        m.aboutToStartAll(s, ctx(s));
        m.startAll(s, ctx(s));
        m.stopAll();
        m.stopAll();
        assertEquals(List.of("early a", "start a", "stop a"), events);
    }

    @Test
    void runningPreparedModuleIsStoppedOnce() {
        ModuleManager m = new ModuleManager(List.of(new Early("a", false, false)), logs::add);
        SmtSettings s = settings(Map.of("a", true));
        m.aboutToStartAll(s, ctx(s));
        m.startAll(s, ctx(s));
        m.stopAll();
        assertEquals(List.of("early a", "start a", "stop a"), events);
    }
}
