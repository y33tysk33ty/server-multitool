package servermultitool.core.blocklog;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import servermultitool.core.blocklog.ExplosionActor.Kind;
import servermultitool.core.blocklog.ExplosionActor.Culprit;

class ExplosionActorTest {
    private static final UUID ALEX = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final Optional<Culprit> PLAYER = Optional.of(Culprit.player(ALEX, "Alex"));
    private static final Optional<Culprit> MACHINE = Optional.of(Culprit.fakePlayer("[Quarry]"));

    @Test
    void tntIsCreditedToThePlayerWhoLitIt() {
        assertEquals(Actor.player(ALEX, "Alex"), ExplosionActor.choose(Kind.TNT, PLAYER, "minecraft:tnt"));
    }

    @Test
    void tntWithoutOwnerIsTnt() {
        assertEquals(Actor.cause("tnt"), ExplosionActor.choose(Kind.TNT, Optional.empty(), "minecraft:tnt"));
    }

    @Test
    void tntLitByAMachineIsTheMachine() {
        assertEquals(Actor.cause("[Quarry]"), ExplosionActor.choose(Kind.TNT, MACHINE, "minecraft:tnt"));
    }

    @Test
    void creeperChasingAPlayerIsCreeperTargetingThem() {
        assertEquals(Actor.creeperTargeting(ALEX, "Alex"),
                ExplosionActor.choose(Kind.CREEPER, PLAYER, "minecraft:creeper"));
    }

    @Test
    void creeperWithoutPlayerTargetIsCreeper() {
        assertEquals(Actor.cause("creeper"),
                ExplosionActor.choose(Kind.CREEPER, Optional.empty(), "minecraft:creeper"));
    }

    @Test
    void creeperChasingAMachineIsCreeper() {
        assertEquals(Actor.cause("creeper"), ExplosionActor.choose(Kind.CREEPER, MACHINE, "minecraft:creeper"));
    }

    @Test
    void otherExplosionCausedByAPlayerIsThatPlayer() {
        assertEquals(Actor.player(ALEX, "Alex"),
                ExplosionActor.choose(Kind.OTHER, PLAYER, "minecraft:end_crystal"));
    }

    @Test
    void otherExplosionCausedByAMachineIsTheMachine() {
        assertEquals(Actor.cause("[Quarry]"), ExplosionActor.choose(Kind.OTHER, MACHINE, "minecraft:tnt_minecart"));
    }

    @Test
    void otherExplosionWithoutPlayerIsTheEntityType() {
        assertEquals(Actor.cause("minecraft:fireball"),
                ExplosionActor.choose(Kind.OTHER, Optional.empty(), "minecraft:fireball"));
    }

    @Test
    void explosionWithNoEntityIsExplosion() {
        assertEquals(Actor.cause("explosion"), ExplosionActor.choose(Kind.OTHER, Optional.empty(), null));
        assertEquals(Actor.cause("explosion"), ExplosionActor.choose(Kind.OTHER, Optional.empty(), ""));
    }
}
