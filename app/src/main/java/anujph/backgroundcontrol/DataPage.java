package anujph.backgroundcontrol;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Flips Background data on Android's own page for an app. Settings keeps a private list of the apps it blocked: it shows
 * any other block as on, and cancels it at the next restart. Only the switch on its page updates that list.
 */
final class DataPage {
    private static final String DUMP = "dumpsys activity com.android.settings/.datausage.AppDataUsageActivity";
    private static final String IN_FRONT = "mResumed=true mStopped=false";
    // Android needs every brace escaped. Class{hash flags flags left,top-right,bottom #id name}. Each level is indented two more spaces
    private static final Pattern VIEW = Pattern.compile("( *)([\\w.$]+)\\{\\w+ (.)(.)(.)\\S* \\S+ (-?\\d+),(-?\\d+)-(-?\\d+),(-?\\d+)( [^\\}]*)?\\}.*");

    /** Where and when this app last tapped. */
    private static volatile int[] tap;
    private static volatile long tappedAt;

    /** Where to tap for Background data, the first of the page's one or two switches. Null unless that page is in front and ready. */
    static int[] read(String dump) {
        for (String activity : dump.split("(?m)^ *ACTIVITY ")) {
            if (!inFront(activity) || !activity.contains("View Hierarchy:")) continue;
            List<int[]> switches = new ArrayList<>();
            boolean ready = true;
            // Indent, left, top and visible (1 or 0) of each parent of the current line
            Deque<int[]> parents = new ArrayDeque<>();
            for (String line : activity.substring(activity.indexOf("View Hierarchy:")).split("\\R")) {
                Matcher m = VIEW.matcher(line);
                if (!m.matches()) {
                    if (parents.isEmpty()) continue;
                    break;
                }
                int indent = m.group(1).length();
                while (!parents.isEmpty() && parents.peek()[0] >= indent) parents.pop();
                int[] in = parents.isEmpty() ? new int[]{0, 0, 0, 1} : parents.peek();
                int left = in[1] + Integer.parseInt(m.group(6)), top = in[2] + Integer.parseInt(m.group(7));
                int width = Integer.parseInt(m.group(8)) - Integer.parseInt(m.group(6)), height = Integer.parseInt(m.group(9)) - Integer.parseInt(m.group(7));
                boolean visible = in[3] == 1 && m.group(3).equals("V");
                parents.push(new int[]{indent, left, top, visible ? 1 : 0});
                String id = m.group(10) == null ? "" : m.group(10);
                if (!visible || width <= 0 || height <= 0 || !id.matches(".*:id/switch_?[wW]idget\\b.*")) continue;
                if (switches.isEmpty()) ready = m.group(5).equals("E");
                switches.add(new int[]{left + width / 2, top + height / 2});
            }
            return ready && (switches.size() == 1 || switches.size() == 2) ? switches.get(0) : null;
        }
        return null;
    }

    /** With the page opening or open. True once Android has the setting, whoever changed it. */
    static boolean flip(Adb adb, int uid, boolean on, BooleanSupplier stop) throws IOException, InterruptedException {
        long end = System.currentTimeMillis() + 8_000, tapped = 0;
        int[] last = null;
        for (int taps = 0; System.currentTimeMillis() < end && !stop.getAsBoolean(); Thread.sleep(50)) {
            String[] look = adb.run(Limits.DATA_OFF + "; echo @@; " + DUMP).split("@@", 2);
            if (Limits.dataOff(look[0]).contains(uid) != on) return true;
            int[] at = look.length == 2 ? read(look[1]) : null;
            // Twice in the same place, so the page has stopped moving. Then time for Android to act on it
            boolean still = at != null && Arrays.equals(at, last);
            last = at;
            if (!still || taps == 2 || System.currentTimeMillis() - tapped < 2_000) continue;
            tap = at;
            tappedAt = System.currentTimeMillis();
            // Looks once more in the same command, in case you just left the page
            adb.run(DUMP + " | grep '" + IN_FRONT + "' > /dev/null && input tap " + at[0] + " " + at[1]);
            tapped = tappedAt = System.currentTimeMillis();
            taps++;
        }
        return Limits.dataOff(adb.run(Limits.DATA_OFF)).contains(uid) != on;
    }

    /** True for a tap this app meant for Android's page. It can still land here if you come back at that very moment. */
    static boolean ownTap(float x, float y) {
        int[] at = tap;
        return at != null && System.currentTimeMillis() - tappedAt < 2_000 && Math.abs(x - at[0]) < 1 && Math.abs(y - at[1]) < 1;
    }

    /** Brings this app back over the page. Does nothing if you have already left the page. */
    static void leave(Adb adb) throws IOException, InterruptedException {
        for (int tries = 0; tries < 3; tries++) {
            if (!inFront(adb.run(DUMP))) return;
            // New task, clear top and single top: closes the page and shows the app as it was. Android can miss a Back press this soon
            adb.run("cmd activity start-activity -f 0x34000000 -n anujph.backgroundcontrol/.MainActivity");
            for (int i = 0; i < 15; i++) {
                if (!inFront(adb.run(DUMP))) return;
                Thread.sleep(100);
            }
        }
    }

    static boolean inFront(String dump) { return dump.contains(IN_FRONT); }
}
