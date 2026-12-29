package anujph.backgroundcontrol;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

public class SavedTest {
    // b1 and b2 share an ID, so they share the background data switch
    private static final Map<String, Integer> APPS = Map.of("a", 10001, "b1", 10002, "b2", 10002, "c", 10003);

    private static Limits off(Set<Integer> data, Set<String> usage) {
        Limits l = new Limits();
        l.dataOff.addAll(data);
        l.usageOff.addAll(usage);
        return l;
    }

    private static Saved saved() {
        Saved s = new Saved();
        s.add(off(Set.of(10001, 10002), Set.of("a", "c")), APPS);
        return s;
    }

    @Test public void nothingToRestoreWhileAllIsOff() {
        Limits same = off(Set.of(10001, 10002), Set.of("a", "c"));
        assertEquals(List.of(), saved().lostData(same, APPS));
        assertEquals(List.of(), saved().lostUsage(same, APPS, Set.of()));
    }

    @Test public void findsWhatCameOnAgain() {
        Limits none = off(Set.of(), Set.of());
        assertEquals(List.of("a", "b1"), saved().lostData(none, APPS));
        assertEquals(List.of("a", "c"), saved().lostUsage(none, APPS, Set.of()));
        assertEquals(List.of("b1"), saved().lostData(off(Set.of(10001), Set.of()), APPS));
        assertEquals(List.of("c"), saved().lostUsage(off(Set.of(), Set.of("a")), APPS, Set.of()));
    }

    @Test public void readingAgainKeepsWhatWasLost() {
        Saved s = saved();
        Limits now = off(Set.of(10003), Set.of("b1"));
        s.add(now, APPS);
        assertEquals(List.of("a", "b1"), s.lostData(now, APPS));
        assertEquals(List.of("a", "c"), s.lostUsage(now, APPS, Set.of()));
        assertEquals(List.of(), s.lostData(off(Set.of(10001, 10002, 10003), Set.of()), APPS));
    }

    @Test public void leavesOutRemovedAndLockedApps() {
        Limits none = off(Set.of(), Set.of());
        none.locked.add("a");
        assertEquals(List.of(), saved().lostUsage(none, APPS, Set.of("c")));
        assertEquals(List.of("c"), saved().lostUsage(none, Map.of("c", 10003), Set.of()));
        assertEquals(List.of(), saved().lostData(none, Map.of("c", 10003)));
    }

    @Test public void forgetsAllAppsThatShareTheSwitch() {
        Saved s = saved();
        s.forgetData(10002, APPS);
        assertEquals(Set.of("a"), s.data);
    }
}
