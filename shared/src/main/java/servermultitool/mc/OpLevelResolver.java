package servermultitool.mc;

/** Pure op-level rule, kept free of Minecraft classes so it can be unit tested. */
final class OpLevelResolver {
    private OpLevelResolver() {
    }

    static boolean opLevelAllows(int playerLevel, int required) {
        return playerLevel >= required;
    }
}
