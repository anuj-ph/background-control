package anujph.backgroundcontrol;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

public class DataPageTest {
    /** Android 17's page, with Background data on. */
    private static String page() throws IOException {
        try (InputStream in = DataPageTest.class.getResourceAsStream("/data-page.txt")) { return new String(in.readAllBytes(), StandardCharsets.UTF_8); }
    }

    private static final String FIRST = "MaterialSwitch{c42a2e6 V.ED.V...", SECOND = "MaterialSwitch{4e46d1f V.ED.V...";

    @Test public void findsBackgroundData() throws IOException {
        assertArrayEquals(new int[]{927, 1379}, DataPage.read(page()));
        // Android hides the second switch while the first is off
        assertArrayEquals(new int[]{927, 1379}, DataPage.read(page().replace(SECOND, "MaterialSwitch{4e46d1f G.ED.V...")));
    }

    @Test public void ignoresOtherScreens() throws IOException {
        assertNull(DataPage.read(""));
        assertNull(DataPage.read("No activities match"));
        assertNull(DataPage.read(page().replace("mResumed=true mStopped=false", "mResumed=false mStopped=true")));
        assertNull(DataPage.read(page().replace("RecyclerView{f311812 V", "RecyclerView{f311812 G")));
    }

    @Test public void ignoresASwitchAndroidWontLetYouChange() throws IOException {
        assertNull(DataPage.read(page().replace(FIRST, "MaterialSwitch{c42a2e6 V..D.V...")));
    }

    @Test public void takesNoTapForItsOwnBeforeItHasTapped() {
        assertFalse(DataPage.ownTap(927, 1379));
    }

    @Test public void picksThePageInFront() throws IOException {
        assertArrayEquals(new int[]{927, 1379}, DataPage.read(page().replace("mResumed=true", "mResumed=false").replace("859,0", "500,0") + page()));
    }
}
