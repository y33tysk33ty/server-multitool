package servermultitool.core.playtime;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** A rank with a tag shows just the tag (it usually names the rank already); without one, its name. */
class RankLabelTest {
    @Test
    void tagWithColourShowsOnlyTheTag() {
        assertEquals("§6[P+]§r", RankLabel.of("Player +", "&6[P+]{name}"));
    }

    @Test
    void multiColourTagKeepsItsColours() {
        // the server's real Player + tag: green brackets and text, orange plus
        assertEquals("§a[Player§6+§a]§r", RankLabel.of("Player +", "&a[Player&6+&a]{name}"));
    }

    @Test
    void noFormatGivesPlainName() {
        assertEquals("Player +", RankLabel.of("Player +", null));
        assertEquals("Player +", RankLabel.of("Player +", ""));
    }

    @Test
    void formatWithoutNamePlaceholderIsAllTag() {
        assertEquals("§6[P+]§r", RankLabel.of("Player +", "&6[P+]"));
    }

    @Test
    void trailingSpaceAfterTagIsDropped() {
        assertEquals("§6[P+]§r", RankLabel.of("Player +", "&6[P+] {name}"));
    }

    @Test
    void colourOnlyShowsTheNameInThatColour() {
        assertEquals("§6Player +§r", RankLabel.of("Player +", "&6{name}"));
    }

    @Test
    void textAfterNameIsIgnored() {
        assertEquals("§5[Supreme Emperor]§r", RankLabel.of("Owner", "&5[Supreme Emperor]{name}&7*"));
    }

    @Test
    void luckPermsPrefixBecomesTheLabel() {
        assertEquals("§a[VIP]§r", RankLabel.of("Vip", "&a[VIP] "));
        assertEquals("§aVip§r", RankLabel.of("Vip", "&a"));
        assertEquals("Vip", RankLabel.of("Vip", null));
        assertEquals("Vip", RankLabel.of("Vip", ""));
    }
}
