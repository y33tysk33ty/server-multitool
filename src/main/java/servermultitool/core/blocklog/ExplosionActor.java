package servermultitool.core.blocklog;

import java.util.Optional;
import java.util.UUID;

/**
 * Picks who an explosion is blamed on. Never guesses a player: when the game does not know one,
 * the cause is recorded instead ({@code #tnt}, {@code #creeper}, {@code #<entity type>} or
 * {@code #explosion}).
 */
public final class ExplosionActor {
    /** What blew up: primed TNT, a creeper, or anything else (or nothing). */
    public enum Kind { TNT, CREEPER, OTHER }

    /** The player tied to an explosion (TNT owner, creeper target or other source); a machine when fake. */
    public record Culprit(UUID uuid, String name, boolean fakePlayer) {
        public static Culprit player(UUID uuid, String name) {
            return new Culprit(uuid, name, false);
        }

        public static Culprit fakePlayer(String name) {
            return new Culprit(null, name, true);
        }
    }

    private ExplosionActor() {
    }

    /**
     * @param culprit TNT: the player who lit it; creeper: the player it was chasing; other: the player
     *                the game names as the indirect source
     * @param exploderTypeId the exploding entity's type id, or null/"" when no entity exploded
     */
    public static Actor choose(Kind kind, Optional<Culprit> culprit, String exploderTypeId) {
        switch (kind) {
            case TNT:
                return culprit.map(ExplosionActor::credited).orElse(Actor.cause("tnt"));
            case CREEPER:
                return culprit.filter(c -> !c.fakePlayer())
                        .map(c -> Actor.creeperTargeting(c.uuid(), c.name()))
                        .orElse(Actor.cause("creeper"));
            default:
                if (culprit.isPresent()) {
                    return credited(culprit.get());
                }
                return exploderTypeId == null || exploderTypeId.isEmpty()
                        ? Actor.cause("explosion")
                        : Actor.cause(exploderTypeId);
        }
    }

    private static Actor credited(Culprit c) {
        return c.fakePlayer() ? Actor.cause(c.name()) : Actor.player(c.uuid(), c.name());
    }
}
