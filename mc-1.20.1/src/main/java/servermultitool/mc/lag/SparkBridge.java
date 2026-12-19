package servermultitool.mc.lag;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Optional;
import java.util.OptionalDouble;
import net.minecraftforge.fml.ModList;
import servermultitool.ServerMultiTool;

/**
 * Reads spark's 10-second TPS and MSPT, by reflection only, so no spark class is needed to compile or load this
 * mod. Exists only when spark is loaded. The spark API is looked up on first use; if anything about it fails, the
 * bridge logs one line and returns empty from then on. Never starts, stops or uploads a profile.
 */
public final class SparkBridge {
    private static final String API = "me.lucko.spark.api.";

    private volatile boolean broken;
    private volatile Lookup lookup;

    private record Lookup(Method get, Method tps, Method mspt, Method doublePoll, Method genericPoll, Method mean,
                          Object tpsWindow, Object msptWindow) {}

    private SparkBridge() {
    }

    /** A bridge when spark is loaded; empty otherwise. */
    public static Optional<SparkBridge> tryCreate() {
        try {
            return ModList.get().isLoaded("spark") ? Optional.of(new SparkBridge()) : Optional.empty();
        } catch (RuntimeException | LinkageError e) {
            return Optional.empty();
        }
    }

    public OptionalDouble tps10s() {
        try {
            Lookup l = lookup();
            if (l == null) {
                return OptionalDouble.empty();
            }
            Object spark = spark(l);
            Object stat = spark == null ? null : l.tps().invoke(spark);
            if (stat == null) {
                return OptionalDouble.empty(); // spark has no number yet
            }
            return OptionalDouble.of(((Number) l.doublePoll().invoke(stat, l.tpsWindow())).doubleValue());
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            fail(e);
            return OptionalDouble.empty();
        }
    }

    public OptionalDouble mspt10s() {
        try {
            Lookup l = lookup();
            if (l == null) {
                return OptionalDouble.empty();
            }
            Object spark = spark(l);
            Object stat = spark == null ? null : l.mspt().invoke(spark);
            if (stat == null) {
                return OptionalDouble.empty();
            }
            Object info = l.genericPoll().invoke(stat, l.msptWindow());
            if (info == null) {
                return OptionalDouble.empty();
            }
            return OptionalDouble.of(((Number) l.mean().invoke(info)).doubleValue());
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            fail(e);
            return OptionalDouble.empty();
        }
    }

    /** spark's API object, or null while spark has not finished starting (its provider throws then). */
    private static Object spark(Lookup l) throws ReflectiveOperationException {
        try {
            return l.get().invoke(null);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof IllegalStateException) {
                return null;
            }
            throw e;
        }
    }

    private Lookup lookup() throws ReflectiveOperationException {
        if (broken) {
            return null;
        }
        Lookup l = lookup;
        if (l == null) {
            Class<?> provider = load(API + "SparkProvider");
            Class<?> spark = load(API + "Spark");
            Class<?> doubleStat = load(API + "statistic.types.DoubleStatistic");
            Class<?> genericStat = load(API + "statistic.types.GenericStatistic");
            Class<?> avgInfo = load(API + "statistic.misc.DoubleAverageInfo");
            l = new Lookup(provider.getMethod("get"), spark.getMethod("tps"), spark.getMethod("mspt"),
                    poll(doubleStat), poll(genericStat), avgInfo.getMethod("mean"),
                    window(API + "statistic.StatisticWindow$TicksPerSecond"),
                    window(API + "statistic.StatisticWindow$MillisPerTick"));
            lookup = l;
        }
        return l;
    }

    private static Method poll(Class<?> type) throws NoSuchMethodException {
        for (Method m : type.getMethods()) {
            if (m.getName().equals("poll") && m.getParameterCount() == 1) {
                return m;
            }
        }
        throw new NoSuchMethodException(type.getSimpleName() + ".poll");
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Object window(String enumName) throws ClassNotFoundException {
        Class enumType = load(enumName);
        return Enum.valueOf(enumType, "SECONDS_10");
    }

    private static Class<?> load(String name) throws ClassNotFoundException {
        try {
            return Class.forName(name, true, SparkBridge.class.getClassLoader());
        } catch (ClassNotFoundException e) {
            ClassLoader context = Thread.currentThread().getContextClassLoader();
            if (context == null) {
                throw e;
            }
            return Class.forName(name, true, context);
        }
    }

    private void fail(Throwable e) {
        if (!broken) {
            broken = true;
            ServerMultiTool.LOGGER.warn("Lag Detective could not read spark's numbers ({}); using the game's own "
                    + "tick times instead.", e.getClass().getSimpleName());
        }
    }
}
