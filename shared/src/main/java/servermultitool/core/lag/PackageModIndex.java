package servermultitool.core.lag;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Maps Java packages to the mod that owns them, so a stack frame can be blamed on a mod. */
public final class PackageModIndex {
    /**
     * Frames of these mods say nothing about which mod is slow; JDK classes map to no mod at all. Neruina runs every
     * mob and machine inside its own code to catch their errors, so it is on the stack whatever is slow.
     */
    public static final Set<String> DEFAULT_IGNORED = Set.of("minecraft", "forge", "neoforge", "servermultitool", "neruina");

    /** Packages that belong to the game, the loader or the JDK: no mod may claim them. */
    private static final List<String> RESERVED_PREFIXES = List.of("net.minecraft", "com.mojang",
            "net.minecraftforge", "net.neoforged", "cpw.mods", "java", "javax", "jdk", "sun");
    private static final Set<String> RESERVED_OWNERS = Set.of("minecraft", "forge", "neoforge");
    private static final String AMBIGUOUS = "";

    private final Map<String, String> packageToMod;

    private PackageModIndex(Map<String, String> packageToMod) {
        this.packageToMod = packageToMod;
    }

    /**
     * Builds the index from the packages each mod file contains. A package claimed by more than one mod is ambiguous
     * and maps to no mod (attribution then moves on to the next frame). Reserved game, loader and JDK packages can
     * only belong to the game or the loader.
     */
    public static PackageModIndex fromModPackages(Map<String, Set<String>> packagesByMod) {
        Map<String, String> owners = new HashMap<>();
        for (Map.Entry<String, Set<String>> e : packagesByMod.entrySet()) {
            String mod = e.getKey();
            for (String pkg : e.getValue()) {
                if (isReserved(pkg) && !RESERVED_OWNERS.contains(mod)) {
                    continue;
                }
                String previous = owners.putIfAbsent(pkg, mod);
                if (previous != null && !previous.equals(mod)) {
                    owners.put(pkg, AMBIGUOUS);
                }
            }
        }
        return new PackageModIndex(owners);
    }

    private static boolean isReserved(String pkg) {
        for (String prefix : RESERVED_PREFIXES) {
            if (pkg.equals(prefix) || pkg.startsWith(prefix + ".")) {
                return true;
            }
        }
        return false;
    }

    public static PackageModIndex of(Map<String, String> packageToMod) {
        return new PackageModIndex(new HashMap<>(packageToMod));
    }

    /** The mod owning the longest package prefix of {@code className}, if any. */
    public Optional<String> modFor(String className) {
        int end = className.lastIndexOf('.');
        while (end > 0) {
            String mod = packageToMod.get(className.substring(0, end));
            if (mod != null) {
                return mod.isEmpty() ? Optional.empty() : Optional.of(mod);
            }
            end = className.lastIndexOf('.', end - 1);
        }
        return Optional.empty();
    }

    /** The mod of the first frame, top down, whose mod is known and not in {@code ignoredMods}. */
    public Optional<String> attribute(StackTraceElement[] frames, Set<String> ignoredMods) {
        for (StackTraceElement frame : frames) {
            Optional<String> mod = modFor(frame.getClassName());
            if (mod.isPresent() && !ignoredMods.contains(mod.get())) {
                return mod;
            }
        }
        return Optional.empty();
    }
}
