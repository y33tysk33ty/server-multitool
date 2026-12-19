package servermultitool.core.crash;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import servermultitool.core.lag.PackageModIndex;

/** Works out which mod a crash or freeze most likely came from. Never throws. */
public final class CrashAttribution {
    private static final List<String> PLUMBING_PREFIXES = List.of("java.", "javax.", "jdk.", "sun.",
            "net.minecraft.", "net.minecraftforge.", "net.neoforged.", "com.mojang.", "org.spongepowered.",
            "cpw.mods.");
    private static final Set<String> PLUMBING_MODS = Set.of("minecraft", "forge", "neoforge");
    private static final String SELF = "servermultitool";
    private static final List<String> MIXIN_PREFIXES = List.of("handler$", "redirect$", "modify$", "wrapOperation$");
    private static final int TOP_FRAMES = 3;

    private CrashAttribution() { }

    /** Walks the throwable's causes, innermost first, and blames the first one that names a mod. */
    public static ModGuess attribute(Throwable t, PackageModIndex idx, Function<String, Optional<String>> mixinOwner) {
        try {
            List<Throwable> chain = new ArrayList<>();
            for (Throwable c = t; c != null && chain.size() < 32 && !chain.contains(c); c = c.getCause()) {
                chain.add(c);
            }
            for (int i = chain.size() - 1; i >= 0; i--) {
                StackTraceElement[] trace = chain.get(i).getStackTrace();
                ModGuess g = attributeTrace(trace, idx, mixinOwner);
                if (g != null) {
                    return g;
                }
            }
            // Nothing names a mod: keep the innermost non-plumbing frames for the fingerprint.
            StackTraceElement[] inner = chain.isEmpty() ? new StackTraceElement[0]
                    : chain.get(chain.size() - 1).getStackTrace();
            return new ModGuess(ModGuess.UNKNOWN, CrashConfidence.POSSIBLE, List.of(),
                    topFrames(inner, idx, mixinOwner, otherModPresent(inner, idx, mixinOwner)));
        } catch (RuntimeException | OutOfMemoryError e) {
            return new ModGuess(ModGuess.UNKNOWN, CrashConfidence.POSSIBLE, List.of(), List.of());
        }
    }

    /** For freezes: the mod that tops the most samples. CERTAIN in every sample, LIKELY at 60 % or more. */
    public static ModGuess attributeSamples(List<StackTraceElement[]> samples, PackageModIndex idx,
                                            Function<String, Optional<String>> mixinOwner) {
        try {
            Map<String, Integer> tops = new LinkedHashMap<>();
            Map<String, Integer> anywhere = new LinkedHashMap<>();
            Map<String, List<StackTraceElement[]>> winners = new LinkedHashMap<>();
            for (StackTraceElement[] s : samples) {
                boolean other = otherModPresent(s, idx, mixinOwner);
                List<String> seen = new ArrayList<>();
                for (StackTraceElement e : s) {
                    String mod = modOf(e, idx, mixinOwner, other);
                    if (mod != null && !seen.contains(mod)) {
                        seen.add(mod);
                    }
                }
                if (!seen.isEmpty()) {
                    tops.merge(seen.get(0), 1, Integer::sum);
                    winners.computeIfAbsent(seen.get(0), k -> new ArrayList<>()).add(s);
                }
                for (String m : seen) {
                    anywhere.merge(m, 1, Integer::sum);
                }
            }
            if (tops.isEmpty()) {
                return vanillaOnly(samples);
            }
            String best = null;
            for (Map.Entry<String, Integer> e : tops.entrySet()) {
                if (best == null || e.getValue() > tops.get(best)) {
                    best = e.getKey();
                }
            }
            int n = samples.size();
            int count = tops.get(best);
            CrashConfidence conf = count == n ? CrashConfidence.CERTAIN
                    : count * 10 >= n * 6 ? CrashConfidence.LIKELY : CrashConfidence.POSSIBLE;
            String top = best;
            List<String> runners = new ArrayList<>(anywhere.keySet());
            runners.remove(top);
            runners.sort((a, b) -> Integer.compare(anywhere.get(b), anywhere.get(a)));
            return new ModGuess(top, conf, runners, commonFrames(winners.get(top), idx, mixinOwner));
        } catch (RuntimeException | OutOfMemoryError e) {
            return new ModGuess(ModGuess.UNKNOWN, CrashConfidence.POSSIBLE, List.of(), List.of());
        }
    }

    /**
     * No sample names a mod: the server was inside the game's own code. Keeps the most common top game frames and
     * names the owner {@link ModGuess#MINECRAFT} (never more than possible). Unknown when there are no game frames.
     */
    private static ModGuess vanillaOnly(List<StackTraceElement[]> samples) {
        List<StackTraceElement[]> usable = new ArrayList<>();
        for (StackTraceElement[] s : samples) {
            if (!gameFrames(s).isEmpty()) {
                usable.add(s);
            }
        }
        if (usable.isEmpty()) {
            return new ModGuess(ModGuess.UNKNOWN, CrashConfidence.POSSIBLE, List.of(), List.of());
        }
        // the most common top-frame list, kept in stack order; ties go to the smaller names (order-independent)
        Map<String, Integer> counts = new java.util.HashMap<>();
        Map<String, List<StackTraceElement>> byKey = new java.util.HashMap<>();
        for (StackTraceElement[] s : usable) {
            List<StackTraceElement> fr = gameFrames(s);
            StringBuilder key = new StringBuilder();
            for (StackTraceElement e : fr) {
                key.append(e.getClassName()).append('#').append(e.getMethodName()).append(';');
            }
            counts.merge(key.toString(), 1, Integer::sum);
            byKey.putIfAbsent(key.toString(), fr);
        }
        String best = null;
        for (String k : counts.keySet()) {
            if (best == null || counts.get(k) > counts.get(best)
                    || (counts.get(k).equals(counts.get(best)) && k.compareTo(best) < 0)) {
                best = k;
            }
        }
        return new ModGuess(ModGuess.MINECRAFT, CrashConfidence.POSSIBLE, List.of(), byKey.get(best));
    }

    /** The top frames that are the game's own (or its loader's), skipping the JVM and this mod. */
    private static List<StackTraceElement> gameFrames(StackTraceElement[] trace) {
        List<StackTraceElement> out = new ArrayList<>();
        if (trace == null) {
            return out;
        }
        for (StackTraceElement e : trace) {
            if (out.size() == TOP_FRAMES) {
                break;
            }
            String c = e.getClassName();
            if (c.startsWith("net.minecraft.") || c.startsWith("net.minecraftforge.") || c.startsWith("net.neoforged.")
                    || c.startsWith("com.mojang.")) {
                out.add(e);
            }
        }
        return out;
    }

    /** The most common top frames across samples; ties go to the smaller name, so the result never depends on order. */
    private static List<StackTraceElement> commonFrames(List<StackTraceElement[]> samples, PackageModIndex idx,
                                                        Function<String, Optional<String>> mixinOwner) {
        return commonFrames(samples, s -> topFrames(s, idx, mixinOwner, otherModPresent(s, idx, mixinOwner)));
    }

    private static List<StackTraceElement> commonFrames(List<StackTraceElement[]> samples,
                                                        Function<StackTraceElement[], List<StackTraceElement>> pick) {
        Map<String, Integer> counts = new java.util.HashMap<>();
        Map<String, StackTraceElement> sample = new java.util.HashMap<>();
        for (StackTraceElement[] s : samples) {
            for (StackTraceElement e : pick.apply(s)) {
                String key = e.getClassName() + "#" + e.getMethodName();
                counts.merge(key, 1, Integer::sum);
                sample.merge(key, e, (a, b) -> a.toString().compareTo(b.toString()) <= 0 ? a : b);
            }
        }
        List<String> keys = new ArrayList<>(counts.keySet());
        keys.sort((a, b) -> counts.get(a).equals(counts.get(b)) ? a.compareTo(b)
                : Integer.compare(counts.get(b), counts.get(a)));
        List<StackTraceElement> out = new ArrayList<>();
        for (String k : keys.subList(0, Math.min(TOP_FRAMES, keys.size()))) {
            out.add(sample.get(k));
        }
        return out;
    }

    private static ModGuess attributeTrace(StackTraceElement[] trace, PackageModIndex idx,
                                           Function<String, Optional<String>> mixinOwner) {
        boolean other = otherModPresent(trace, idx, mixinOwner);
        String first = null;
        boolean firstClear = false;
        List<String> mods = new ArrayList<>();
        for (StackTraceElement e : trace) {
            if (isPlumbing(e, idx, mixinOwner, other)) {
                continue;
            }
            String mod = ownerOf(e, idx, mixinOwner);
            if (first == null && mod == null) {
                first = ""; // first non-plumbing frame names no mod: deeper frames only give a possible
                continue;
            }
            if (mod != null && !mods.contains(mod)) {
                mods.add(mod);
                if (first == null) {
                    first = mod;
                    firstClear = true;
                }
            }
        }
        if (mods.isEmpty()) {
            return null;
        }
        String modId = mods.get(0);
        CrashConfidence conf = CrashConfidence.POSSIBLE;
        if (firstClear) {
            conf = CrashConfidence.LIKELY;
            if (trace.length > 0) {
                String site = ownerOf(trace[0], idx, mixinOwner);
                if (modId.equals(site)) {
                    conf = CrashConfidence.CERTAIN;
                }
            }
        }
        return new ModGuess(modId, conf, mods.subList(1, mods.size()), topFrames(trace, idx, mixinOwner, other));
    }

    private static List<StackTraceElement> topFrames(StackTraceElement[] trace, PackageModIndex idx,
                                                     Function<String, Optional<String>> mixinOwner, boolean other) {
        List<StackTraceElement> out = new ArrayList<>();
        if (trace == null) {
            return out;
        }
        for (StackTraceElement e : trace) {
            if (out.size() == TOP_FRAMES) {
                break;
            }
            if (!isPlumbing(e, idx, mixinOwner, other)) {
                out.add(e);
            }
        }
        return out;
    }

    /** The mod of a non-plumbing frame, or null when plumbing or unknown. */
    private static String modOf(StackTraceElement e, PackageModIndex idx,
                                Function<String, Optional<String>> mixinOwner, boolean other) {
        return isPlumbing(e, idx, mixinOwner, other) ? null : ownerOf(e, idx, mixinOwner);
    }

    private static String ownerOf(StackTraceElement e, PackageModIndex idx,
                                  Function<String, Optional<String>> mixinOwner) {
        String mixin = mixinOwnerOf(e, mixinOwner);
        if (mixin != null) {
            return mixin;
        }
        return idx.modFor(e.getClassName()).orElse(null);
    }

    private static boolean otherModPresent(StackTraceElement[] trace, PackageModIndex idx,
                                           Function<String, Optional<String>> mixinOwner) {
        if (trace == null) {
            return false;
        }
        for (StackTraceElement e : trace) {
            if (isPlumbing(e, idx, mixinOwner, true)) {
                continue;
            }
            String mod = ownerOf(e, idx, mixinOwner);
            if (mod != null && !SELF.equals(mod)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isPlumbing(StackTraceElement e, PackageModIndex idx,
                                       Function<String, Optional<String>> mixinOwner, boolean otherModPresent) {
        if (isMixinHandler(e.getMethodName()) && mixinOwnerOf(e, mixinOwner) != null) {
            return false; // a mod's mixin handler merged into a game class
        }
        String cls = e.getClassName();
        for (String p : PLUMBING_PREFIXES) {
            if (cls.startsWith(p)) {
                return true;
            }
        }
        Optional<String> mod = idx.modFor(cls);
        if (mod.isPresent()) {
            if (PLUMBING_MODS.contains(mod.get())) {
                return true;
            }
            if (SELF.equals(mod.get()) && otherModPresent) {
                return true;
            }
        }
        return cls.startsWith(SELF + ".") && otherModPresent;
    }

    private static String mixinOwnerOf(StackTraceElement e, Function<String, Optional<String>> mixinOwner) {
        if (!isMixinHandler(e.getMethodName())) {
            return null;
        }
        Optional<String> owner = mixinOwner.apply(e.getClassName() + "#" + e.getMethodName());
        return owner != null && owner.isPresent() ? owner.get() : null;
    }

    private static boolean isMixinHandler(String method) {
        for (String p : MIXIN_PREFIXES) {
            if (method.startsWith(p)) {
                return true;
            }
        }
        return false;
    }
}
