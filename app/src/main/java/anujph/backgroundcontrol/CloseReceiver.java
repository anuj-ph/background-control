package anujph.backgroundcontrol;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.util.Log;

/** Turns Wireless debugging off if you went from the app to an Android page and never came back. */
public class CloseReceiver extends BroadcastReceiver {
    private static final long MINUTE = 60_000;

    static void later(Context c) {
        c.getSystemService(AlarmManager.class).setWindow(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + 3 * MINUTE, 10 * MINUTE, intent(c));
    }

    static void cancel(Context c) { c.getSystemService(AlarmManager.class).cancel(intent(c)); }

    private static PendingIntent intent(Context c) {
        return PendingIntent.getBroadcast(c, 0, new Intent(c, CloseReceiver.class), PendingIntent.FLAG_IMMUTABLE);
    }

    @Override public void onReceive(Context c, Intent i) {
        PendingResult wait = goAsync();
        new Thread(() -> {
            try { Adb.get(c).shut(); } catch (Exception e) { Log.w("CloseReceiver", e); }
            wait.finish();
        }).start();
    }
}
