package anujph.backgroundcontrol;

import java.util.HashSet;
import java.util.Set;

/** What Android currently limits, and the shell commands that read and change it. */
final class Limits {
    static final String DATA_OFF = "cmd netpolicy list restrict-background-blacklist";
    private static final String CUT = "@@";

    final Set<Integer> dataOff = new HashSet<>();
    final Set<String> usageOff = new HashSet<>();
    /** Android always lets these run, so their usage switch does nothing. */
    final Set<String> locked = new HashSet<>();
    /** Apps you set to Unrestricted battery use. */
    final Set<String> unrestricted = new HashSet<>();

    static String read(int user) {
        return DATA_OFF + "; echo " + CUT
                + "; cmd appops query-op --user " + user + " RUN_ANY_IN_BACKGROUND ignore; echo " + CUT
                + "; cmd deviceidle whitelist";
    }

    /** The same changes Android's own switch makes. Turning it off ends Unrestricted, so turning it on can bring that back. */
    static String usage(String pkg, int user, int targetSdk, boolean on, boolean unrestricted) {
        String set = "cmd appops set --user " + user + " " + pkg + " ";
        String mode = on ? " allow" : " ignore";
        return set + "RUN_ANY_IN_BACKGROUND" + mode
                + (targetSdk < 26 ? " && " + set + "RUN_IN_BACKGROUND" + mode : "")
                + (on && !unrestricted ? "" : " && cmd deviceidle whitelist " + (on ? "+" : "-") + pkg);
    }

    static Set<Integer> dataOff(String out) {
        if (!out.contains("UIDs:")) throw new IllegalArgumentException(out);
        Set<Integer> uids = new HashSet<>();
        for (String s : out.substring(out.indexOf("UIDs:") + 5).trim().split("\\s+"))
            if (s.matches("\\d+")) uids.add(Integer.parseInt(s));
        return uids;
    }

    static Limits parse(String out) {
        String[] part = out.split(CUT, -1);
        if (part.length != 3) throw new IllegalArgumentException(out);
        Limits l = new Limits();
        l.dataOff.addAll(dataOff(part[0]));
        for (String s : part[1].split("\\R")) if (s.trim().matches("[\\w.]+")) l.usageOff.add(s.trim());
        for (String s : part[2].split("\\R")) {
            String[] f = s.trim().split(",");
            if (f.length == 3 && f[0].equals("system")) l.locked.add(f[1]);
            if (f.length == 3 && f[0].equals("user")) l.unrestricted.add(f[1]);
        }
        return l;
    }
}
