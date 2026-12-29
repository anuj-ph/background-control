package anujph.backgroundcontrol;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import io.github.muntashirakon.adb.android.AdbMdns;

/** Takes the pairing code in a notification, because Android cancels the code when you leave its screen. */
public class PairService extends Service {
    private static final String CODE = "code", CANCEL = "cancel";
    private static final String CODE_SHOWN = "Type the 6-digit code";
    private static final int ID = 1;
    private static final long GIVE_UP = 10 * 60_000;

    static volatile boolean running;
    private final Handler timer = new Handler(Looper.getMainLooper());
    private AdbMdns find;
    private volatile int port;
    private volatile boolean busy;
    private long alerted;

    @Override public void onCreate() {
        super.onCreate();
        running = true;
    }

    private void giveUp() {
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        if (i != null && CANCEL.equals(i.getAction())) { giveUp(); return START_NOT_STICKY; }
        timer.removeCallbacksAndMessages(null);
        timer.postDelayed(this::giveUp, GIVE_UP);
        Bundle typed = i == null ? null : RemoteInput.getResultsFromIntent(i);
        String code = typed == null ? "" : String.valueOf(typed.getCharSequence(CODE)).replaceAll("\\D", "");
        startForeground(ID, typed == null ? ask(port > 0 ? CODE_SHOWN : "Tap Pair device with pairing code") : note("Pairing…", null).build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
        if (find == null) {
            find = new AdbMdns(this, AdbMdns.SERVICE_TYPE_TLS_PAIRING, (host, p) -> found(p));
            find.start();
        }
        if (typed != null && !busy) {
            busy = true;
            new Thread(() -> pair(code)).start();
        }
        return START_NOT_STICKY;
    }

    /** A code is on screen, so pop up the box for it. */
    private void found(int p) {
        boolean shown = port <= 0 && p > 0;
        port = p;
        long now = SystemClock.elapsedRealtime();
        // The same code can be announced again. Don't disturb someone typing it
        if (!shown || busy || (alerted > 0 && now - alerted < 60_000)) return;
        alerted = now;
        getSystemService(NotificationManager.class).notify(ID, Notification.Builder.recoverBuilder(this, ask(CODE_SHOWN)).setOnlyAlertOnce(false).build());
    }

    private void pair(String code) {
        Notification next;
        boolean done = false;
        try {
            for (int i = 0; i < 40 && port <= 0; i++) Thread.sleep(250);
            if (port <= 0) next = ask("No pairing code is showing. Tap Pair device with pairing code first");
            else if (code.length() != 6) next = ask("The code has 6 digits. Try again");
            else {
                Adb.get(this).pair("127.0.0.1", port, code);
                Adb.prefs(this).edit().putBoolean("paired", true).apply();
                next = note("Paired", "Tap to go back to the app").setAutoCancel(true).build();
                done = true;
            }
        } catch (Exception e) {
            Log.w("PairService", "Pairing failed", e);
            next = ask("That didn't work. Get a new code and try again");
        }
        busy = false;
        startForeground(ID, next, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
        if (done) {
            // Stopping at once can leave the old notification showing
            SystemClock.sleep(1500);
            stopForeground(STOP_FOREGROUND_DETACH);
            stopSelf();
        }
    }

    private Notification ask(String text) {
        PendingIntent reply = PendingIntent.getForegroundService(this, 1, new Intent(this, PairService.class), PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return note("Pair with Stop Background Apps", text).addAction(new Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_stat), "Enter code", reply)
                .addRemoteInput(new RemoteInput.Builder(CODE).setLabel("6-digit code").build()).build())
                .addAction(new Notification.Action.Builder(null, "Cancel", PendingIntent.getService(this, 2, new Intent(this, PairService.class).setAction(CANCEL), PendingIntent.FLAG_IMMUTABLE)).build()).build();
    }

    private Notification.Builder note(String title, String text) {
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel("pair", "Pairing", NotificationManager.IMPORTANCE_HIGH));
        Notification.Builder b = new Notification.Builder(this, "pair").setSmallIcon(R.drawable.ic_stat).setContentTitle(title).setContentText(text).setOnlyAlertOnce(true)
                .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_IMMUTABLE));
        b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        return b;
    }

    @Override public void onDestroy() {
        running = false;
        timer.removeCallbacksAndMessages(null);
        if (find != null) find.stop();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent i) { return null; }
}
