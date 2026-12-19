package servermultitool.core.playtime;

import java.util.regex.Pattern;

/**
 * How a rank is shown to players: its tag in its colours (the part of FTB Ranks' {@code ftbranks.name_format}
 * before {@code {name}}, or the whole prefix in LuckPerms), or its display name when it has no tag.
 */
public final class RankLabel {
    private RankLabel() {}

    private static final Pattern AMP_CODE = Pattern.compile("&([0-9a-fk-orA-FK-OR])");
    private static final Pattern SECTION_CODE = Pattern.compile("§[0-9a-fk-orA-FK-OR]");

    /**
     * A rank with a tag shows just the tag in its colours (tags usually name the rank already, e.g. "[Player+]"):
     * ("Player +", "&a[Player&6+&a]{name}") → "§a[Player§6+§a]§r". A colour with no tag shows the name in that
     * colour; no format at all → the plain display name.
     */
    public static String of(String displayName, String nameFormat) {
        if (nameFormat == null || nameFormat.isEmpty()) return displayName;
        int at = nameFormat.indexOf("{name}");
        String prefix = AMP_CODE.matcher(at >= 0 ? nameFormat.substring(0, at) : nameFormat).replaceAll("§$1").stripTrailing();
        if (prefix.isEmpty()) return displayName;
        boolean noVisibleTag = SECTION_CODE.matcher(prefix).replaceAll("").isBlank();
        return noVisibleTag ? prefix + displayName + "§r" : prefix + "§r";
    }
}
