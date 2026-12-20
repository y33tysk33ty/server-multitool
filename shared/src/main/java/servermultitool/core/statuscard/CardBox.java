package servermultitool.core.statuscard;

/** One titled box on the card; {@code inline} puts it next to its neighbours. */
public record CardBox(String name, String value, boolean inline) {
}
