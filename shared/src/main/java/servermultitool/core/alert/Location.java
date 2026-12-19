package servermultitool.core.alert;

public record Location(String dimension, int x, int y, int z) {
    public String describe() {
        String name = switch (dimension) {
            case "minecraft:overworld" -> "Overworld";
            case "minecraft:the_nether" -> "Nether";
            case "minecraft:the_end" -> "End";
            default -> dimension;
        };
        return name + " " + x + "/" + y + "/" + z;
    }
}
