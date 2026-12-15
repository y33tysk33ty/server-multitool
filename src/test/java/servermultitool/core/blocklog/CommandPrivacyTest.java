package servermultitool.core.blocklog;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

class CommandPrivacyTest {
    private static final CommandPrivacy PRIVACY =
            new CommandPrivacy(List.of("msg", "tell", "w", "login", "register"));

    @Test
    void privateCommandKeepsOnlyItsName() {
        assertEquals("msg", PRIVACY.trim("/msg Bob hi"));
        assertEquals("login", PRIVACY.trim("/login hunter2"));
    }

    @Test
    void nameMatchIgnoresCaseButKeepsTypedCase() {
        assertEquals("MSG", PRIVACY.trim("/MSG Bob hi"));
    }

    @Test
    void namespacePrefixIsIgnoredForMatchingButKept() {
        assertEquals("minecraft:tell", PRIVACY.trim("/minecraft:tell Bob hi"));
    }

    @Test
    void executeRunFollowsToInnerCommand() {
        assertEquals("execute as @s run msg", PRIVACY.trim("/execute as @s run msg Bob hi"));
    }

    @Test
    void executeWithPublicInnerCommandIsKeptWhole() {
        assertEquals("execute as @s run say hi", PRIVACY.trim("/execute as @s run say hi"));
    }

    @Test
    void executeWithoutRunIsKeptWhole() {
        assertEquals("execute as @s", PRIVACY.trim("/execute as @s"));
    }

    @Test
    void publicCommandIsKeptWithoutSlash() {
        assertEquals("gamemode creative", PRIVACY.trim("/gamemode creative"));
    }

    @Test
    void whitespaceAroundIsTrimmed() {
        assertEquals("w", PRIVACY.trim("  /w   Bob x"));
        assertEquals("gamemode   creative", PRIVACY.trim("  /gamemode   creative  "));
    }

    @Test
    void emptyStaysEmpty() {
        assertEquals("", PRIVACY.trim(""));
        assertEquals("", PRIVACY.trim("/"));
    }

    @Test
    void fakeRunInsideQuotedSelectorDoesNotLeak() {
        assertEquals("execute as @e[name=\"x run y\"] run msg",
                PRIVACY.trim("/execute as @e[name=\"x run y\"] run msg Bob hi"));
    }

    @Test
    void fakeRunInsideBracketsDoesNotLeak() {
        assertEquals("execute as @e[tag=run] run msg",
                PRIVACY.trim("/execute as @e[tag=run] run msg Bob hi"));
    }

    @Test
    void privateNameAfterExecuteFailsClosedEvenWithoutParsableRun() {
        assertEquals("execute as @e[name=\"x msg", PRIVACY.trim("/execute as @e[name=\"x msg Bob hi"));
        assertEquals("execute as @s positioned ~ ~ ~ tell", PRIVACY.trim("/execute as @s positioned ~ ~ ~ tell Bob hi"));
    }

    @Test
    void nestedExecuteFollowsToInnerPrivateCommand() {
        assertEquals("execute as @s run execute at @s run msg",
                PRIVACY.trim("/execute as @s run execute at @s run msg Bob hi"));
    }

    @Test
    void namespacedExecuteIsFollowed() {
        assertEquals("minecraft:execute as @s run msg",
                PRIVACY.trim("/minecraft:execute as @s run msg Bob hi"));
    }

    @Test
    void configuredNamesAreNormalised() {
        CommandPrivacy p = new CommandPrivacy(List.of("/msg", " Tell ", "minecraft:w", "  /Minecraft:Login "));
        assertEquals("msg", p.trim("/msg Bob hi"));
        assertEquals("tell", p.trim("/tell Bob hi"));
        assertEquals("w", p.trim("/w Bob hi"));
        assertEquals("login", p.trim("/login pw"));
    }

    @Test
    void customPrivateNameIsHonoured() {
        assertEquals("warp", new CommandPrivacy(List.of("warp")).trim("/warp home"));
    }
}
