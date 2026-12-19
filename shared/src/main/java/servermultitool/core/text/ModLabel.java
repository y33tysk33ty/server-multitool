package servermultitool.core.text;

/** A mod id as staff should read it (Crash and Lag Detective share it): the game's own code is "Minecraft itself". */
public final class ModLabel {
    public static final String MINECRAFT = "minecraft";

    private ModLabel() {
    }

    public static String of(Texts t, String modId) {
        return MINECRAFT.equalsIgnoreCase(modId == null ? "" : modId.trim()) ? t.get("crash.mod.minecraft") : modId;
    }
}
