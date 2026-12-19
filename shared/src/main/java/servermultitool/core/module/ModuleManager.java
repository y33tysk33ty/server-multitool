package servermultitool.core.module;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import servermultitool.core.config.SmtSettings;

/** Starts and stops modules; one failing module never stops the others. */
public final class ModuleManager {
    private final Map<String, SmtModule> modules = new LinkedHashMap<>();
    private final Map<String, ModuleState> states = new LinkedHashMap<>();
    private final Map<String, String> failures = new LinkedHashMap<>();
    /** Modules whose onServerAboutToStart ran (even if it failed): they may own threads, so stopAll stops them. */
    private final Set<String> prepared = new LinkedHashSet<>();
    private final Consumer<String> log;

    public ModuleManager(List<SmtModule> modules, Consumer<String> log) {
        this.log = log;
        for (SmtModule m : modules) {
            if (this.modules.putIfAbsent(m.id(), m) != null) {
                throw new IllegalArgumentException("duplicate module id: " + m.id());
            }
        }
    }

    public Set<String> ids() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(modules.keySet()));
    }

    /** Calls {@link SmtModule#onServerAboutToStart} on enabled modules; a module that fails here is not started. */
    public synchronized void aboutToStartAll(SmtSettings s, ModuleContext ctx) {
        for (SmtModule m : modules.values()) {
            String id = m.id();
            if (!s.moduleEnabled().getOrDefault(id, true)) {
                continue;
            }
            prepared.add(id);
            try {
                m.onServerAboutToStart(ctx);
            } catch (Exception | LinkageError e) {
                String reason = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                states.put(id, ModuleState.FAILED);
                failures.put(id, reason);
                log.accept("module " + id + " failed to prepare for start: " + reason);
            }
        }
    }

    public synchronized void startAll(SmtSettings s, ModuleContext ctx) {
        for (SmtModule m : modules.values()) {
            String id = m.id();
            if (!s.moduleEnabled().getOrDefault(id, true)) {
                states.put(id, ModuleState.DISABLED);
                continue;
            }
            if (states.get(id) == ModuleState.FAILED) {
                continue; // failed in onServerAboutToStart
            }
            try {
                m.start(ctx);
                states.put(id, ModuleState.RUNNING);
            } catch (Exception | LinkageError e) {
                String reason = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                states.put(id, ModuleState.FAILED);
                failures.put(id, reason);
                log.accept("module " + id + " failed to start: " + reason);
            }
        }
    }

    /** The settings parsers of the modules that have one, in module order. */
    public Map<String, ModuleSettingsParser<?>> settingsParsers() {
        Map<String, ModuleSettingsParser<?>> out = new LinkedHashMap<>();
        for (SmtModule m : modules.values()) {
            m.settingsParser().ifPresent(p -> out.put(m.id(), p));
        }
        return out;
    }

    /** Tells every running module about new settings; a module that fails stays running. */
    public synchronized void reloadAll(SmtSettings s) {
        for (SmtModule m : modules.values()) {
            if (states.get(m.id()) != ModuleState.RUNNING) {
                continue;
            }
            try {
                m.onSettingsReloaded(s);
            } catch (Exception | LinkageError e) {
                String reason = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                log.accept("module " + m.id() + " failed to apply new settings: " + reason);
            }
        }
    }

    /**
     * Stops every running module, and every module that got as far as {@link SmtModule#onServerAboutToStart} (even
     * one that failed there or in start), since it may own threads. A prepared module is stopped once.
     */
    public synchronized void stopAll() {
        Set<String> wasPrepared = new LinkedHashSet<>(prepared);
        prepared.clear();
        for (SmtModule m : new ArrayList<>(modules.values())) {
            boolean running = states.get(m.id()) == ModuleState.RUNNING;
            if (!running && !wasPrepared.contains(m.id())) {
                continue;
            }
            try {
                m.stop();
            } catch (Exception | LinkageError e) {
                log.accept("module " + m.id() + " failed to stop: " + e.getMessage());
            }
        }
    }

    public synchronized Map<String, ModuleState> states() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(states));
    }

    public synchronized Optional<String> failureReason(String id) {
        return Optional.ofNullable(failures.get(id));
    }
}
