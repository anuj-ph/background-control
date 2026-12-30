package anujph.backgroundcontrol;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;

import org.junit.Test;

import java.util.Set;

public class LimitsTest {
    @Test public void readsLimits() {
        Limits l = Limits.parse("Restrict background blacklisted UIDs: 10123 10200 \r\n@@\r\ncom.a\r\ncom.b_c\r\n@@\r\n"
                + "system-excidle,com.x,10001\r\nsystem,com.google.android.gms,10002\r\nuser,com.y,10003\r\n");
        assertEquals(Set.of(10123, 10200), l.dataOff);
        assertEquals(Set.of("com.a", "com.b_c"), l.usageOff);
        assertEquals(Set.of("com.google.android.gms"), l.locked);
        assertEquals(Set.of("com.y"), l.unrestricted);
    }

    @Test public void readsNoLimits() {
        Limits l = Limits.parse("Restrict background blacklisted UIDs: none\n@@\nNo operations.\n@@\n");
        assertEquals(Set.of(), l.dataOff);
        assertEquals(Set.of(), l.usageOff);
    }

    @Test public void rejectsErrors() {
        assertThrows(IllegalArgumentException.class, () -> Limits.parse("Permission denied\n@@\n@@\n"));
        assertThrows(IllegalArgumentException.class, () -> Limits.parse(""));
    }

    @Test public void turningOffEndsUnrestrictedAndTurningOnBringsItBack() {
        assertEquals("cmd appops set --user 0 com.a RUN_ANY_IN_BACKGROUND ignore && cmd deviceidle whitelist -com.a", Limits.usage("com.a", 0, 35, false, true));
        assertEquals("cmd appops set --user 0 com.a RUN_ANY_IN_BACKGROUND allow && cmd deviceidle whitelist +com.a", Limits.usage("com.a", 0, 35, true, true));
        assertFalse(Limits.usage("com.a", 0, 35, true, false).contains("whitelist"));
    }
}
