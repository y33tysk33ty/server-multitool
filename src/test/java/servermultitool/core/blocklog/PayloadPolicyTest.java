package servermultitool.core.blocklog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import org.junit.jupiter.api.Test;

class PayloadPolicyTest {
    @Test
    void alwaysKeepsEvenForTheOwner() {
        assertTrue(PayloadPolicy.keep(PayloadRule.ALWAYS, "steve", Optional.of("steve")));
        assertTrue(PayloadPolicy.keep(PayloadRule.ALWAYS, "#tnt", Optional.empty()));
    }

    @Test
    void ifNotOwnerKeepsWhenOwnerUnknown() {
        assertTrue(PayloadPolicy.keep(PayloadRule.IF_NOT_OWNER, "steve", Optional.empty()));
    }

    @Test
    void ifNotOwnerKeepsWhenSomeoneElsePlacedIt() {
        assertTrue(PayloadPolicy.keep(PayloadRule.IF_NOT_OWNER, "steve", Optional.of("alex")));
    }

    @Test
    void ifNotOwnerDropsWhenTheActorPlacedIt() {
        assertFalse(PayloadPolicy.keep(PayloadRule.IF_NOT_OWNER, "steve", Optional.of("steve")));
    }

    @Test
    void noneNeverKeeps() {
        assertFalse(PayloadPolicy.keep(PayloadRule.NONE, "steve", Optional.empty()));
        assertFalse(PayloadPolicy.keep(PayloadRule.NONE, "steve", Optional.of("alex")));
    }

    @Test
    void payloadOfExactlyTheCapIsKept() {
        byte[] data = new byte[2 * 1024];
        assertSame(data, PayloadPolicy.capped(data, 2));
    }

    @Test
    void payloadOneByteOverTheCapBecomesTheMarker() {
        assertEquals(0, PayloadPolicy.capped(new byte[2 * 1024 + 1], 2).length);
    }
}
