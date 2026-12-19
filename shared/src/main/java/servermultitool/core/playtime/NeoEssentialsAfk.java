package servermultitool.core.playtime;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.UUID;
import java.util.function.Consumer;
import servermultitool.core.text.Texts;

/**
 * Keeps NeoEssentials' AFK state (its tag in the player list, messages and kick) the same as Playtime's. Found by name,
 * so it needs nothing of NeoEssentials to build. A problem is logged once and ends the link until the settings are reloaded.
 */
public final class NeoEssentialsAfk implements OtherAfk {
    private static final String MANAGER = "com.zerog.neoessentials.chat.AfkManager";
    /** The reason NeoEssentials' own timer gives; it leaves this one out of its message. */
    private static final String TIMER_REASON = "Inactive";

    private final Texts texts;
    private final Consumer<String> warn;
    private final Method getInstance;
    private final Method updateActivity;
    private final Method isAfk;
    private final Method setAfkStatus;
    private final Method tracking;
    private final Method trackMovement;
    private final Method trackInteractions;
    private final Field announcesGone;
    private final Field announcesBack;
    private boolean broken;

    private NeoEssentialsAfk(Class<?> manager, Texts texts, Consumer<String> warn) throws NoSuchMethodException {
        this.texts = texts;
        this.warn = warn;
        this.getInstance = manager.getMethod("getInstance");
        this.updateActivity = manager.getMethod("updateActivity", UUID.class);
        this.isAfk = manager.getMethod("isAfk", UUID.class);
        this.setAfkStatus = manager.getMethod("setAfkStatus", UUID.class, boolean.class, String.class);
        this.tracking = manager.getMethod("isEnableActivityTracking");
        this.trackMovement = manager.getMethod("isTrackMovement");
        this.trackInteractions = manager.getMethod("isTrackInteractions");
        this.announcesGone = field(manager, "broadcastAfkMessages");
        this.announcesBack = field(manager, "broadcastReturnMessages");
    }

    /** Only call this when NeoEssentials is installed. */
    public static OtherAfk connect(Texts texts, Consumer<String> warn) {
        try {
            return connect(Class.forName(MANAGER), texts, warn);
        } catch (ClassNotFoundException | LinkageError e) {
            warn.accept(texts.get("playtime.log.afkLinkFailed", e.getClass().getSimpleName()));
            return NONE;
        }
    }

    static OtherAfk connect(Class<?> manager, Texts texts, Consumer<String> warn) {
        try {
            return new NeoEssentialsAfk(manager, texts, warn);
        } catch (NoSuchMethodException | LinkageError e) {
            warn.accept(texts.get("playtime.log.afkLinkFailed", e.getClass().getSimpleName()));
            return NONE;
        }
    }

    private static Field field(Class<?> manager, String name) {
        try {
            Field f = manager.getDeclaredField(name);
            f.setAccessible(true);
            return f;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null; // then it counts as announcing, which is what NeoEssentials does unless told otherwise
        }
    }

    @Override
    public void active(UUID player) {
        call(updateActivity, player);
    }

    @Override
    public void gone(UUID player, boolean timer) {
        if (!isAfk(player)) {
            call(setAfkStatus, player, true, timer ? TIMER_REASON : null);
        }
    }

    @Override
    public boolean isAfk(UUID player) {
        return Boolean.TRUE.equals(call(isAfk, player));
    }

    @Override
    public boolean announces(boolean gone) {
        if (broken) {
            return false;
        }
        Field f = gone ? announcesGone : announcesBack;
        try {
            return f == null || f.getBoolean(getInstance.invoke(null));
        } catch (ReflectiveOperationException | RuntimeException e) {
            return true;
        }
    }

    @Override
    public void checkSettings() {
        if (!Boolean.TRUE.equals(call(tracking))) {
            return;
        }
        if (Boolean.TRUE.equals(call(trackMovement))) {
            warn.accept(texts.get("playtime.log.afkTracksMovement"));
        }
        if (Boolean.TRUE.equals(call(trackInteractions))) {
            warn.accept(texts.get("playtime.log.afkTracksInteractions"));
        }
    }

    private Object call(Method m, Object... args) {
        if (broken) {
            return null;
        }
        try {
            return m.invoke(getInstance.invoke(null), args);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            broken = true;
            Throwable cause = e.getCause() == null ? e : e.getCause();
            warn.accept(texts.get("playtime.log.afkLinkFailed", cause.getClass().getSimpleName()));
            return null;
        }
    }
}
