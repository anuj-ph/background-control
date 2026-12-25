package anujph.backgroundcontrol;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class DataPageTest {
    private static String node(String pkg, boolean checkable, boolean checked, boolean enabled, String bounds) {
        return "<node index=\"0\" text=\"\" package=\"" + pkg + "\" checkable=\"" + checkable + "\" checked=\"" + checked + "\" clickable=\"true\" enabled=\"" + enabled + "\" bounds=\"" + bounds + "\">";
    }

    private static final String ROW = node("com.android.settings", false, false, true, "[0,1300][1080,1500]");
    private static final String SECOND = node("com.android.settings", true, true, true, "[859,1600][996,1700]");

    @Test public void findsBackgroundData() {
        assertTrue(DataPage.read(node("com.android.settings", true, true, true, "[1,1][3,3]") + SECOND).checked);
        DataPage p = DataPage.read(ROW + node("com.android.settings", true, false, true, "[859,1381][996,1507]"));
        assertFalse(p.checked);
        assertEquals(927, p.x);
        assertEquals(1444, p.y);
    }

    @Test public void ignoresOtherScreens() {
        assertNull(DataPage.read(""));
        assertNull(DataPage.read(ROW + SECOND));
        assertNull(DataPage.read(node("com.android.settings", true, false, true, "[1,1][3,3]") + SECOND));
        assertNull(DataPage.read(node("anujph.backgroundcontrol", true, true, true, "[1,1][2,2]").repeat(2)));
        assertNull(DataPage.read(node("com.android.settings", true, true, false, "[1,1][2,2]") + SECOND));
    }
}
