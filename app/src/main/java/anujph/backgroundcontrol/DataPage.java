package anujph.backgroundcontrol;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Flips Background data on Android's own page for an app. Settings keeps a private list of the apps it blocked: it shows
 * any other block as on, and cancels it at the next restart. Only the switch on its page updates that list.
 */
final class DataPage {
    private static final String FILE = "/data/local/tmp/stop-background-apps.xml";
    private static final Pattern NODE = Pattern.compile("<node [^>]*>"), BOUNDS = Pattern.compile("bounds=\"\\[(\\d+),(\\d+)]\\[(\\d+),(\\d+)]\"");

    final boolean checked;
    final int x, y;

    private DataPage(boolean checked, int x, int y) {
        this.checked = checked;
        this.x = x;
        this.y = y;
    }

    /** Background data is the page's first switch. The second, Unrestricted, is there only while the first is on. Null on any other screen. */
    static DataPage read(String xml) {
        List<String> switches = new ArrayList<>();
        for (Matcher m = NODE.matcher(xml); m.find(); )
            if (m.group().contains("package=\"com.android.settings\"") && m.group().contains("checkable=\"true\"")) switches.add(m.group());
        if (switches.isEmpty() || !switches.get(0).contains("enabled=\"true\"")) return null;
        boolean checked = switches.get(0).contains("checked=\"true\"");
        if (switches.size() != (checked ? 2 : 1)) return null;
        Matcher b = BOUNDS.matcher(switches.get(0));
        if (!b.find()) return null;
        return new DataPage(checked, (Integer.parseInt(b.group(1)) + Integer.parseInt(b.group(3))) / 2,
                (Integer.parseInt(b.group(2)) + Integer.parseInt(b.group(4))) / 2);
    }

    /** With the page opening or open. False if it could not be done in time. */
    static boolean flip(Adb adb, int uid, boolean on) throws IOException, InterruptedException {
        long end = System.currentTimeMillis() + 20_000;
        for (int taps = 0; taps < 4 && System.currentTimeMillis() < end; ) {
            DataPage page = read(adb.run("uiautomator dump " + FILE + " >/dev/null 2>&1; cat " + FILE + " 2>/dev/null; rm -f " + FILE));
            if (page == null) { Thread.sleep(300); continue; }
            boolean off = Limits.dataOff(adb.run(Limits.DATA_OFF)).contains(uid);
            if (page.checked == on && off != on) return true;
            adb.run("input tap " + page.x + " " + page.y);
            taps++;
            Thread.sleep(500);
        }
        return false;
    }
}
