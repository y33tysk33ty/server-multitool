package servermultitool.core.alert;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class LocationTest {
    @Test
    void describesVanillaDimensions() {
        assertEquals("Overworld 120/64/-340", new Location("minecraft:overworld", 120, 64, -340).describe());
        assertEquals("Nether 1/2/3", new Location("minecraft:the_nether", 1, 2, 3).describe());
        assertEquals("End 1/2/3", new Location("minecraft:the_end", 1, 2, 3).describe());
        assertEquals("mekanism:space 1/2/3", new Location("mekanism:space", 1, 2, 3).describe());
    }
}
