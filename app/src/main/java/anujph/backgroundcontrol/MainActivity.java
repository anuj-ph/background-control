package anujph.backgroundcontrol;

import android.Manifest;
import android.app.Activity;
import android.app.AppOpsManager;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Process;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.text.Collator;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.github.muntashirakon.adb.AdbPairingRequiredException;

public class MainActivity extends Activity {
    private record App(String pkg, String name, int uid, int targetSdk, boolean system) { }

    private static final int USER = Process.myUid() / 100_000;
    // One at a time, in order, and shared so a rotated screen carries on
    private static final ExecutorService shell = Executors.newSingleThreadExecutor();
    private final ExecutorService icons = Executors.newFixedThreadPool(2);

    private final Map<String, Drawable> iconCache = new HashMap<>();
    private final Rows rows = new Rows();
    private List<App> all = new ArrayList<>(), shown = new ArrayList<>();
    private Limits limits;
    private boolean started, connected, left, flipping, away;
    /** Set when you come back during a flip, so it stops. Not when the flip itself goes back. */
    private volatile boolean cameBack, leaving;
    /** A switch tapped before the last one finished. */
    private Runnable next;
    private long opened;
    private TextView message;
    private Button action;
    private ListView list;
    private EditText search;
    private CheckBox system;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.main);
        int dark = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        getWindow().getInsetsController().setSystemBarsAppearance(getResources().getConfiguration().isNightModeActive() ? 0 : dark, dark);
        message = findViewById(R.id.message);
        action = findViewById(R.id.action);
        search = findViewById(R.id.search);
        system = findViewById(R.id.system);
        list = findViewById(R.id.list);
        list.setAdapter(rows);
        list.setOnItemClickListener((p, v, at, id) -> visit(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", shown.get(at).pkg, null))));
        system.setOnCheckedChangeListener((v, on) -> filter());
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int c, int d) { }
            @Override public void onTextChanged(CharSequence s, int a, int c, int d) { filter(); }
            @Override public void afterTextChanged(Editable s) { }
        });
        findViewById(R.id.root).setOnApplyWindowInsetsListener((v, in) -> {
            android.graphics.Insets i = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            v.setPadding(i.left, i.top, i.right, i.bottom);
            return WindowInsets.CONSUMED;
        });
    }

    @Override protected void onStart() {
        super.onStart();
        started = true;
        if (!flipping) icons.execute(this::loadApps);
        CloseReceiver.cancel(this);
        away = false;
        if (flipping) {
            if (!leaving) cameBack = true;
            return;
        }
        connect();
        runNext();
    }

    @Override protected void onStop() {
        super.onStop();
        started = false;
        // Keep the connection while on an Android page opened from here
        if (flipping || away) CloseReceiver.later(this);
        else shut();
    }

    private void shut() {
        connected = false;
        refresh();
        if (!isChangingConfigurations()) shell.execute(() -> {
            try { Adb.get(this).shut(); } catch (Exception e) { Log.w("Main", e); }
        });
    }

    @Override protected void onDestroy() {
        icons.shutdownNow();
        super.onDestroy();
    }

    private void loadApps() {
        PackageManager pm = getPackageManager();
        Set<String> launchable = new HashSet<>();
        pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0).forEach(r -> launchable.add(r.activityInfo.packageName));
        List<App> found = new ArrayList<>();
        for (ApplicationInfo a : pm.getInstalledApplications(0)) {
            if (a.packageName.equals(getPackageName())) continue;
            boolean sys = (a.flags & ApplicationInfo.FLAG_SYSTEM) != 0 && !launchable.contains(a.packageName);
            found.add(new App(a.packageName, a.loadLabel(pm).toString().trim(), a.uid, a.targetSdkVersion, sys));
        }
        Collator order = Collator.getInstance();
        found.sort((x, y) -> order.compare(x.name, y.name));
        runOnUiThread(() -> {
            if (found.equals(all)) return;
            all = found;
            filter();
        });
    }

    private void filter() {
        String q = search.getText().toString().trim().toLowerCase(Locale.ROOT);
        shown = new ArrayList<>();
        for (App a : all)
            if ((system.isChecked() || !a.system) && (a.name.toLowerCase(Locale.ROOT).contains(q) || a.pkg.contains(q))) shown.add(a);
        findViewById(R.id.none).setVisibility(shown.isEmpty() && !all.isEmpty() ? View.VISIBLE : View.GONE);
        rows.notifyDataSetChanged();
    }

    /** Updates the rows on screen where they are. Redrawing the list would drop a tap that is under way. */
    private void refresh() {
        for (int i = 0; i < list.getChildCount(); i++) {
            int at = list.getFirstVisiblePosition() + i;
            if (at < shown.size()) rows.getView(at, list.getChildAt(i), list);
        }
    }

    private void connect() {
        if (!Adb.prefs(this).getBoolean("paired", false)) { setUp(); return; }
        if (!Adb.onWifi(this)) { say("Connect to Wi-Fi to change settings. Android only allows this over Wi-Fi.", "Try again", this::connect); return; }
        if (!connected) say("Connecting…", null, null);
        shell.execute(() -> {
            try {
                Adb adb = Adb.get(this);
                boolean mayTurnOn = Adb.canSwitchDebugging(this);
                if (!adb.open(mayTurnOn ? 30_000 : 12_000)) {
                    ui(() -> {
                        if (mayTurnOn) say("Couldn't connect. If Android asks about wireless debugging, tick Always allow on this network, then Allow.", "Try again", this::connect);
                        else say("Couldn't connect. Turn on Wireless debugging and tick Always allow on this network, then come back here.", "Open settings", this::wirelessDebugging);
                    });
                    return;
                }
                Limits now = withRetry(a -> {
                    a.takeOver();
                    return Limits.parse(a.run(Limits.read(USER)));
                });
                ui(() -> { limits = now; connected = true; say(null, null, null); refresh(); });
            } catch (AdbPairingRequiredException e) {
                Adb.prefs(this).edit().putBoolean("paired", false).apply();
                ui(this::setUp);
            } catch (Exception e) {
                failed(e);
            }
        });
    }

    private interface Task<T> { T run(Adb adb) throws Exception; }

    /** Android can drop the connection, such as when the network changes, so connect again and retry once. */
    private <T> T withRetry(Task<T> task) throws Exception {
        Adb adb = Adb.get(this);
        try {
            return task.run(adb);
        } catch (IOException e) {
            Log.w("Main", "Trying again", e);
            try { adb.disconnect(); } catch (IOException ignored) { }
            if (!adb.open(15_000)) throw e;
            return task.run(adb);
        }
    }

    private void change(String command) {
        shell.execute(() -> {
            try {
                Limits now = withRetry(adb -> {
                    String said = adb.run(command).trim();
                    if (!said.isEmpty()) Log.i("Main", said);
                    return Limits.parse(adb.run(Limits.read(USER)));
                });
                // Show what Android now has, not what was tapped
                ui(() -> { limits = now; refresh(); });
            } catch (Exception e) {
                failed(e);
            }
        });
    }

    /** Opens Android's page for the app, flips the switch there and comes back. */
    private void changeData(App a, boolean on) {
        Log.i("Main", (flipping ? "Next: " : "Now: ") + a.pkg + " data " + on);
        if (flipping) { next = () -> changeData(a, on); return; }
        cameBack = leaving = false;
        flipping = true;
        if (!open(new Intent(Settings.ACTION_IGNORE_BACKGROUND_DATA_RESTRICTIONS_SETTINGS, Uri.fromParts("package", a.pkg, null)).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION))) {
            flipping = false;
            refresh();
            return;
        }
        // In split screen the page isn't where the tap would land
        boolean manual = isInMultiWindowMode();
        shell.execute(() -> {
            boolean done = false;
            Limits now = null;
            try {
                done = !manual && withRetry(adb -> DataPage.flip(adb, a.uid, on, () -> cameBack));
                // Show it before coming back, so the next tap starts from the new setting
                if (done) runOnUiThread(() -> {
                    if (on) limits.dataOff.remove(a.uid);
                    else limits.dataOff.add(a.uid);
                    refresh();
                });
                if (done && !cameBack) {
                    leaving = true;
                    withRetry(adb -> { DataPage.leave(adb); return null; });
                }
                now = withRetry(adb -> Limits.parse(adb.run(Limits.read(USER))));
            } catch (Exception e) {
                Log.w("Main", e);
            }
            boolean flipped = done;
            Limits read = now;
            runOnUiThread(() -> {
                flipping = false;
                if (read != null) limits = read;
                refresh();
                if (started) {
                    if (read == null) { connected = false; connect(); }
                    runNext();
                    return;
                }
                // Still on Android's page, or not quite back yet. Coming back reads the setting again
                away = true;
                if (flipped) return;
                next = null;
                Toast.makeText(this, "Change Background data here, then go back", Toast.LENGTH_LONG).show();
            });
        });
    }

    @Override public boolean dispatchTouchEvent(android.view.MotionEvent e) {
        if (e.getAction() != android.view.MotionEvent.ACTION_MOVE) Log.i("Main", "TOUCH " + e.getAction() + " " + (int) e.getX() + "," + (int) e.getY() + " flipping " + flipping + " connected " + connected);
        return super.dispatchTouchEvent(e);
    }

    @Override public void onWindowFocusChanged(boolean has) {
        super.onWindowFocusChanged(has);
        Log.i("Main", "FOCUS " + has);
    }

    private void runNext() {
        Runnable r = next;
        next = null;
        if (r != null) r.run();
    }

    private void failed(Exception e) {
        Log.w("Main", e);
        try { Adb.get(this).disconnect(); } catch (Exception ignored) { }
        ui(() -> {
            connected = false;
            refresh();
            say("Lost the connection to Android.", "Reconnect", this::connect);
        });
    }

    private void ui(Runnable r) { runOnUiThread(() -> { if (started) r.run(); }); }

    /** Asks only for what is still missing. */
    private void setUp() {
        if (!Adb.onWifi(this)) { say("Connect to Wi-Fi to set up. Android only allows this over Wi-Fi.", "Try again", this::connect); return; }
        say("Pair once so this app can see and change these settings. Tap Pair, then:\n\n"
                + "1. Open Wireless debugging. Turn it on and tick Always allow on this network.\n"
                + "2. Tap Pair device with pairing code.\n3. Type the code in the notification that pops up.", "Pair", this::pair);
    }

    /** Android 17 hides whether Developer options are on, but when they are off it shuts their page at once. */
    private void bounced() {
        say("Android closed Developer options right away, so they may be off.\n\nTap Build number 7 times, then come back here.", "Go to Build number",
                () -> open(at(Settings.ACTION_DEVICE_INFO_SETTINGS, "build_number")));
    }

    @Override protected void onPause() {
        super.onPause();
        left = opened > 0;
    }

    @Override protected void onResume() {
        super.onResume();
        if (!left) return;
        if (SystemClock.elapsedRealtime() - opened < 3000 && limits == null) bounced();
        opened = 0;
        left = false;
    }

    private void pair() {
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
            return;
        }
        Adb.turnOnDebugging(this);
        startForegroundService(new Intent(this, PairService.class));
        wirelessDebugging();
    }

    @Override public void onRequestPermissionsResult(int code, String[] asked, int[] given) {
        if (given.length > 0 && given[0] == PackageManager.PERMISSION_GRANTED) pair();
        else say("Pairing needs notifications, because the code is typed into one.", "Allow notifications",
                () -> open(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName())));
    }

    private void wirelessDebugging() {
        opened = SystemClock.elapsedRealtime();
        open(at(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS, "toggle_adb_wireless"));
    }

    /** A settings page, scrolled to one row. */
    private static Intent at(String page, String row) {
        Bundle args = new Bundle();
        args.putString(":settings:fragment_args_key", row);
        return new Intent(page).putExtra(":settings:fragment_args_key", row).putExtra(":settings:show_fragment_args", args);
    }

    private boolean open(Intent i) {
        try {
            startActivity(i);
            return true;
        } catch (RuntimeException e) {
            Toast.makeText(this, "Couldn't open that screen", Toast.LENGTH_LONG).show();
            return false;
        }
    }

    /** Opens an Android page and keeps the connection for coming back. */
    private void visit(Intent i) { away = open(i) && connected; }

    private void say(String text, String button, Runnable tap) {
        findViewById(R.id.card).setVisibility(text == null ? View.GONE : View.VISIBLE);
        message.setText(text);
        action.setVisibility(button == null ? View.GONE : View.VISIBLE);
        action.setText(button);
        action.setOnClickListener(v -> tap.run());
    }

    private final class Rows extends BaseAdapter {
        @Override public int getCount() { return shown.size(); }
        @Override public Object getItem(int at) { return shown.get(at); }
        @Override public long getItemId(int at) { return at; }

        @Override public View getView(int at, View v, ViewGroup parent) {
            if (v == null) v = getLayoutInflater().inflate(R.layout.row, parent, false);
            App a = shown.get(at);
            ((TextView) v.findViewById(R.id.name)).setText(a.name);
            icon(v.findViewById(R.id.icon), a.pkg);
            boolean known = limits != null, locked = known && limits.locked.contains(a.pkg);
            // System parts share one ID, which Android does not let be limited
            set(v, R.id.data, R.id.data_unknown, a.name + ", background data", connected && a.uid % 100_000 >= Process.FIRST_APPLICATION_UID,
                    known ? !limits.dataOff.contains(a.uid) : null, on -> changeData(a, on));
            set(v, R.id.usage, R.id.usage_unknown, a.name + ", background usage", connected && !locked,
                    known ? (Boolean) (locked || !limits.usageOff.contains(a.pkg)) : usage(a), on -> change(Limits.usage(a.pkg, USER, a.targetSdk, on)));
            return v;
        }

        /** Android lets any app see this one, so it can show before pairing. Null if it won't say. */
        private Boolean usage(App a) {
            try {
                int mode = getSystemService(AppOpsManager.class).unsafeCheckOpRawNoThrow("android:run_any_in_background", a.uid, a.pkg);
                return mode == AppOpsManager.MODE_ERRORED ? null : (Boolean) (mode != AppOpsManager.MODE_IGNORED);
            } catch (RuntimeException e) {
                return null;
            }
        }

        /** Shows a dash instead of a switch while the setting is unknown. */
        private void set(View row, int id, int unknown, String label, boolean enabled, Boolean on, java.util.function.Consumer<Boolean> changed) {
            Switch s = row.findViewById(id);
            s.setOnCheckedChangeListener(null);
            s.setContentDescription(label);
            s.setEnabled(enabled);
            s.setChecked(on != null && on);
            s.setVisibility(on == null ? View.INVISIBLE : View.VISIBLE);
            row.findViewById(unknown).setVisibility(on == null ? View.VISIBLE : View.GONE);
            s.setOnCheckedChangeListener((CompoundButton b, boolean now) -> changed.accept(now));
        }

        private void icon(ImageView v, String pkg) {
            v.setTag(pkg);
            v.setImageDrawable(iconCache.get(pkg));
            if (iconCache.containsKey(pkg) || icons.isShutdown()) return;
            icons.execute(() -> {
                Drawable d;
                try { d = getPackageManager().getApplicationIcon(pkg); } catch (PackageManager.NameNotFoundException e) { return; }
                runOnUiThread(() -> { iconCache.put(pkg, d); if (pkg.equals(v.getTag())) v.setImageDrawable(d); });
            });
        }
    }
}
