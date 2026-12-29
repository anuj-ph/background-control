package anujph.backgroundcontrol;

import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** The switches you turned off, by app, so they can be put back if they come on again, such as after a restart. */
final class Saved {
    final Set<String> data = new TreeSet<>(), usage = new TreeSet<>();
    /** Apps that had Unrestricted battery use before their usage was turned off. */
    final Set<String> unrestricted = new TreeSet<>();

    static Saved load(SharedPreferences p) {
        Saved s = new Saved();
        s.data.addAll(p.getStringSet("data", Set.of()));
        s.usage.addAll(p.getStringSet("usage", Set.of()));
        s.unrestricted.addAll(p.getStringSet("unrestricted", Set.of()));
        return s;
    }

    void store(SharedPreferences p) {
        p.edit().putStringSet("data", new HashSet<>(data)).putStringSet("usage", new HashSet<>(usage)).putStringSet("unrestricted", new HashSet<>(unrestricted)).apply();
    }

    /** Remembers everything that is off now. Never forgets, because what is missing may have been lost. */
    void add(Limits now, Map<String, Integer> uids) {
        uids.forEach((pkg, uid) -> {
            if (now.dataOff.contains(uid)) data.add(pkg);
            if (now.usageOff.contains(pkg)) usage.add(pkg);
        });
    }

    /** Installed apps whose background data was off and is on again. Apps that share an ID share the switch, so one of each. */
    List<String> lostData(Limits now, Map<String, Integer> uids) {
        List<String> lost = new ArrayList<>();
        Set<Integer> seen = new HashSet<>(now.dataOff);
        for (String pkg : data) if (uids.containsKey(pkg) && seen.add(uids.get(pkg))) lost.add(pkg);
        return lost;
    }

    /** The same for background usage, leaving out apps that Android won't let be limited. */
    List<String> lostUsage(Limits now, Map<String, Integer> uids, Set<String> locked) {
        List<String> lost = new ArrayList<>();
        for (String pkg : usage) if (uids.containsKey(pkg) && !now.usageOff.contains(pkg) && !now.locked.contains(pkg) && !locked.contains(pkg)) lost.add(pkg);
        return lost;
    }

    void forgetData(int uid, Map<String, Integer> uids) { data.removeIf(pkg -> Integer.valueOf(uid).equals(uids.get(pkg))); }
}
