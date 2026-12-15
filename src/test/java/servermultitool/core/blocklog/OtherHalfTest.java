package servermultitool.core.blocklog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import org.junit.jupiter.api.Test;

class OtherHalfTest {
    private static final Position P = new Position("w", 10, 64, -5);

    @Test
    void lowerDoorHalfGetsUpperAbove() {
        assertEquals(Optional.of(new OtherHalf(new Position("w", 10, 65, -5),
                        "minecraft:oak_door[facing=north,half=upper,hinge=left,open=false,powered=false]")),
                OtherHalf.of(P, "minecraft:oak_door[facing=north,half=lower,hinge=left,open=false,powered=false]"));
    }

    @Test
    void upperHalfGetsLowerBelow() {
        assertEquals(Optional.of(new OtherHalf(new Position("w", 10, 63, -5), "minecraft:tall_grass[half=lower]")),
                OtherHalf.of(P, "minecraft:tall_grass[half=upper]"));
    }

    @Test
    void bedFootGetsHeadInFacingDirection() {
        assertEquals(Optional.of(new OtherHalf(new Position("w", 11, 64, -5),
                        "minecraft:red_bed[facing=east,occupied=false,part=head]")),
                OtherHalf.of(P, "minecraft:red_bed[facing=east,occupied=false,part=foot]"));
        assertEquals(Optional.of(new OtherHalf(new Position("w", 10, 64, -4),
                        "minecraft:red_bed[facing=south,occupied=false,part=head]")),
                OtherHalf.of(P, "minecraft:red_bed[facing=south,occupied=false,part=foot]"));
    }

    @Test
    void bedHeadGetsFootBehind() {
        assertEquals(Optional.of(new OtherHalf(new Position("w", 10, 64, -4),
                        "minecraft:red_bed[facing=north,occupied=false,part=foot]")),
                OtherHalf.of(P, "minecraft:red_bed[facing=north,occupied=false,part=head]"));
        assertEquals(Optional.of(new OtherHalf(new Position("w", 11, 64, -5),
                        "minecraft:red_bed[facing=west,occupied=false,part=foot]")),
                OtherHalf.of(P, "minecraft:red_bed[facing=west,occupied=false,part=head]"));
    }

    @Test
    void singleBlocksHaveNone() {
        assertTrue(OtherHalf.of(P, "minecraft:stone").isEmpty());
        assertTrue(OtherHalf.of(P, "minecraft:oak_stairs[facing=east,half=top,shape=straight,waterlogged=false]")
                .isEmpty(), "stairs' half is top/bottom, not a two-block half");
        assertTrue(OtherHalf.of(P, "minecraft:red_bed[occupied=false,part=foot]").isEmpty(), "no facing");
        assertTrue(OtherHalf.of(P, "minecraft:chest{Items:[]}").isEmpty());
    }
}
