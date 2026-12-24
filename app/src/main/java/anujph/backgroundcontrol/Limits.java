package anujph.backgroundcontrol;

import java.util.HashSet;
import java.util.Set;

/** What Android currently limits, and the shell commands that read and change it. */
final class Limits {
    private static final String CUT = "@@";

    final Set<Integer> dataOff = new HashSet<>();
    final Set<String> usageOff = new HashSet<>();
    /** Android always lets these run, so their usage switch does nothing. */
    final Set<String> locked = new HashSet<>();

    static String read(int user) {
        return "cmd netpolicy list restrict-background-blacklist; echo " + CUT
                + "; cmd appops query-op --user " + user + " RUN_ANY_IN_BACKGROUND ignore; echo " + CUT
                + "; cmd deviceidle whitelist";
    }

    static String data(int uid, boolean on) {
        return "cmd netpolicy " + (on ? "remove" : "add") + " restrict-background-blacklist " + uid;
    }

    /** The same changes Android's own switch makes. */
    static String usage(String pkg, int user, int targetSdk, boolean on) {
        String set = "cmd appops set --user " + user + " " + pkg + " ";
        String mode = on ? " allow" : " ignore";
        return set + "RUN_ANY_IN_BACKGROUND" + mode
                + (targetSdk < 26 ? "; " + set + "RUN_IN_BACKGROUND" + mode : "")
                + (on ? "" : "; cmd deviceidle whitelist -" + pkg);
    }

    static Limits parse(String out) {
        String[] part = out.split(CUT, -1);
        if (part.length != 3 || !part[0].contains("UIDs:")) throw new IllegalArgumentException(out);
        Limits l = new Limits();
        for (String s : part[0].substring(part[0].indexOf("UIDs:") + 5).trim().split("\\s+"))
            if (s.matches("\\d+")) l.dataOff.add(Integer.parseInt(s));
        for (String s : part[1].split("\\R")) if (s.trim().matches("[\\w.]+")) l.usageOff.add(s.trim());
        for (String s : part[2].split("\\R")) {
            String[] f = s.trim().split(",");
            if (f.length == 3 && f[0].equals("system")) l.locked.add(f[1]);
        }
        return l;
    }
}
