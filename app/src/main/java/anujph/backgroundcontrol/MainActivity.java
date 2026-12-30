package anujph.backgroundcontrol;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.AppOpsManager;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Process;
import android.os.SystemClock;
import android.provider.Settings;
import android.provider.Telephony;
import android.telecom.TelecomManager;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.MotionEvent;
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
import android.widget.PopupMenu;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.text.Collator;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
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
    private Map<String, App> byName = new HashMap<>();
    private Map<String, Integer> uids = new HashMap<>();
    /** The Phone, Messages and device admin apps. Android's own page won't limit these. */
    private Set<String> vital = Set.of();
    private Limits limits;
    private Saved saved;
    static volatile boolean visible;
    private boolean started, connected, left, flipping, away;
    /** Set when you come back during a flip, so it stops. Not when the flip itself goes back. */
    private volatile boolean cameBack, leaving;
    /** A switch tapped before the last one finished. */
    private Runnable next;
    /** Background data switches still to do after Restore or Turn everything on. */
    private final Deque<App> jobs = new ArrayDeque<>();
    private final List<String> skipped = new ArrayList<>();
    private boolean jobsOn;
    private int jobsTotal, misses;
    /** Usage changes on their way to Android. Until they are done, or the settings are read again, what is off isn't known. */
    private int pending;
    private boolean fresh;
    private long opened, flippedAt;
    private TextView message;
    private Button action, other;
    private ListView list;
    private EditText search;
    private CheckBox system, onlyOff;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.main);
        int dark = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        getWindow().getInsetsController().setSystemBarsAppearance(getResources().getConfiguration().isNightModeActive() ? 0 : dark, dark);
        message = findViewById(R.id.message);
        action = findViewById(R.id.action);
        other = findViewById(R.id.other);
        search = findViewById(R.id.search);
        system = findViewById(R.id.system);
        onlyOff = findViewById(R.id.only_off);
        saved = Saved.load(savedPrefs());
        findViewById(R.id.more).setOnClickListener(this::more);
        list = findViewById(R.id.list);
        list.setAdapter(rows);
        list.setOnItemClickListener((p, v, at, id) -> visit(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", shown.get(at).pkg, null))));
        system.setOnCheckedChangeListener((v, on) -> filter());
        onlyOff.setOnCheckedChangeListener((v, on) -> filter());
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
        started = visible = true;
        if (!flipping) icons.execute(this::loadApps);
        away = fresh = false;
        if (flipping) {
            if (!leaving) cameBack = true;
            return;
        }
        // You left part way, so ask again instead of carrying on by itself
        if (SystemClock.elapsedRealtime() - flippedAt > 3_000) jobs.clear();
        connect();
        runNext();
    }

    @Override protected void onStop() {
        super.onStop();
        started = visible = false;
        // Keep the connection while on an Android page opened from here, and debugging on while pairing
        if (flipping || away || PairService.running) CloseReceiver.later(this);
        else shut();
    }

    /** Drops this app's own tap for Android's page, if it lands here because you just came back. */
    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        return DataPage.ownTap(e.getRawX(), e.getRawY()) || super.dispatchTouchEvent(e);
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
        Set<String> needed = new HashSet<>();
        TelecomManager phone = getSystemService(TelecomManager.class);
        if (phone != null) needed.add(phone.getDefaultDialerPackage());
        if (pm.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)) needed.add(Telephony.Sms.getDefaultSmsPackage(this));
        DevicePolicyManager policy = getSystemService(DevicePolicyManager.class);
        List<ComponentName> admins = policy == null ? null : policy.getActiveAdmins();
        if (admins != null) admins.forEach(a -> needed.add(a.getPackageName()));
        runOnUiThread(() -> {
            if (found.equals(all) && needed.equals(vital)) return;
            vital = needed;
            all = found;
            byName = new HashMap<>();
            uids = new HashMap<>();
            for (App a : found) { byName.put(a.pkg, a); uids.put(a.pkg, a.uid); }
            filter();
            check();
        });
    }

    private void filter() {
        String q = search.getText().toString().trim().toLowerCase(Locale.ROOT);
        shown = new ArrayList<>();
        for (App a : all)
            if ((system.isChecked() || !a.system) && (!onlyOff.isChecked() || isOff(a)) && (a.name.toLowerCase(Locale.ROOT).contains(q) || a.pkg.contains(q))) shown.add(a);
        findViewById(R.id.none).setVisibility(shown.isEmpty() && !all.isEmpty() ? View.VISIBLE : View.GONE);
        rows.notifyDataSetChanged();
    }

    private boolean isOff(App a) {
        return limits == null ? Boolean.FALSE.equals(usage(a)) : limits.dataOff.contains(a.uid) || limits.usageOff.contains(a.pkg);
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
        if (!connected) say("Connecting…");
        shell.execute(() -> {
            try {
                Adb adb = Adb.get(this);
                boolean mayTurnOn = Adb.canSwitchDebugging(this);
                if (!adb.open(mayTurnOn ? 30_000 : 12_000)) {
                    ui(() -> {
                        if (mayTurnOn) say("Couldn't connect. If Android asks about wireless debugging, tick Always allow on this network, then Allow.\n\nAndroid also forgets a pairing after 7 days without use. Then pair again.", "Try again", this::connect, "Pair again", this::pair);
                        else say("Couldn't connect. Turn on Wireless debugging and tick Always allow on this network, then come back here.", "Open settings", this::wirelessDebugging, "Pair again", this::pair);
                    });
                    return;
                }
                Limits now = withRetry(a -> {
                    a.takeOver();
                    return Limits.parse(a.run(Limits.read(USER)));
                });
                ui(() -> {
                    limits = now;
                    connected = fresh = true;
                    if (jobs.isEmpty()) say(null);
                    if (onlyOff.isChecked()) filter();
                    refresh();
                    check();
                });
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

    private SharedPreferences savedPrefs() { return getSharedPreferences("saved", MODE_PRIVATE); }

    /** Saves the switches that are off, and offers to put back any that came on again. */
    private void check() {
        if (!started || !connected || !fresh || flipping || pending > 0 || !jobs.isEmpty() || uids.isEmpty()) return;
        saved.add(limits, uids);
        saved.store(savedPrefs());
        List<App> data = apps(saved.lostData(limits, uids)), usage = apps(saved.lostUsage(limits, uids, vital));
        int lost = data.size() + usage.size();
        if (lost == 0) say(null);
        else say(lost == 1 ? "1 switch you turned off is on again." : lost + " switches you turned off are on again.",
                "Restore", () -> setAll(usage, data, false), "Leave on", () -> {
                    saved.data.removeIf(p -> uids.containsKey(p) && !limits.dataOff.contains(uids.get(p)));
                    saved.usage.removeIf(p -> uids.containsKey(p) && !limits.usageOff.contains(p));
                    check();
                });
    }

    private List<App> apps(List<String> pkgs) {
        List<App> found = new ArrayList<>();
        for (String p : pkgs) found.add(byName.get(p));
        return found;
    }

    /** Background usage goes at once, then background data app by app on Android's pages. */
    private void setAll(List<App> usage, List<App> data, boolean on) {
        if (!connected || flipping) return;
        jobs.clear();
        skipped.clear();
        misses = 0;
        jobsOn = on;
        jobsTotal = data.size();
        if (!data.isEmpty() && isInMultiWindowMode()) {
            Toast.makeText(this, "For background data, use this app in full screen", Toast.LENGTH_LONG).show();
            data = List.of();
        }
        jobs.addAll(data);
        if (usage.isEmpty()) { runNext(); return; }
        say("Changing background usage…");
        changeUsage(usage, on, this::runNext);
    }

    private void more(View button) {
        PopupMenu menu = new PopupMenu(this, button);
        menu.getMenu().add("Turn everything on").setEnabled(connected && !flipping).setOnMenuItemClickListener(i -> { everythingOn(); return true; });
        menu.getMenu().add("Pair again").setOnMenuItemClickListener(i -> { pair(); return true; });
        menu.getMenu().add("What the switches do").setOnMenuItemClickListener(i -> {
            new AlertDialog.Builder(this).setTitle("What the switches do").setPositiveButton("OK", null).setMessage(
                    "Background data off: the app can't use mobile data or other metered networks unless it's open. Android still allows Wi-Fi.\n\n"
                    + "Background usage off: the app can't run unless it's open. " + NO_PUSH + "\n\n"
                    + "This app saves every switch you turn off. If any come on again, such as after a restart, it offers to restore them.").show();
            return true;
        });
        menu.show();
    }

    private static final String NO_PUSH = "It gets no push messages at all, so you can miss chats, calls, sign-in codes and bank alerts.";

    private void everythingOn() {
        List<App> usage = new ArrayList<>(), data = new ArrayList<>();
        Set<Integer> seen = new HashSet<>();
        for (App a : all) {
            if (limits.usageOff.contains(a.pkg)) usage.add(a);
            if (limits.dataOff.contains(a.uid) && seen.add(a.uid)) data.add(a);
        }
        int off = usage.size() + data.size();
        if (off == 0) { Toast.makeText(this, "Everything is already on", Toast.LENGTH_SHORT).show(); return; }
        new AlertDialog.Builder(this).setTitle("Turn everything on?")
                .setMessage((off == 1 ? "1 switch is" : off + " switches are") + " off. They stay saved, so you can restore them afterwards.")
                .setPositiveButton("Turn on", (d, w) -> setAll(usage, data, true)).setNegativeButton("Cancel", null).show();
    }

    /** One switch, tapped by you. The first time one is turned off, says what that costs. */
    private void tapUsage(App a, boolean on) {
        if (!on && !savedPrefs().getBoolean("warned", false)) {
            new AlertDialog.Builder(this).setTitle("Turn off background usage?")
                    .setMessage(a.name + " won't run unless it's open. " + NO_PUSH + " Leave this on for those apps.\n\nThis message shows only once.")
                    .setPositiveButton("Turn off", (d, w) -> {
                        savedPrefs().edit().putBoolean("warned", true).apply();
                        tapUsage(a, false);
                    })
                    .setNegativeButton("Cancel", null).setOnDismissListener(d -> refresh()).show();
            return;
        }
        if (!connected) { refresh(); return; }
        if (on) saved.usage.remove(a.pkg);
        else if (!saved.usage.contains(a.pkg)) saved.unrestricted.remove(a.pkg);
        changeUsage(List.of(a), on, this::check);
    }

    private void changeUsage(List<App> apps, boolean on, Runnable then) {
        List<String> commands = new ArrayList<>();
        for (App a : apps) {
            if (!on && limits.unrestricted.contains(a.pkg)) saved.unrestricted.add(a.pkg);
            commands.add(Limits.usage(a.pkg, USER, a.targetSdk, on, saved.unrestricted.contains(a.pkg)));
        }
        saved.store(savedPrefs());
        pending++;
        shell.execute(() -> {
            try {
                StringBuilder said = new StringBuilder();
                // A few at a time, so none runs into the time limit
                for (int i = 0; i < commands.size(); i += 10) {
                    String some = String.join("; ", commands.subList(i, Math.min(i + 10, commands.size())));
                    String answer = withRetry(adb -> adb.run(some));
                    said.append(answer);
                }
                if (said.length() > 0) Log.i("Main", said.toString());
                Limits now = withRetry(adb -> Limits.parse(adb.run(Limits.read(USER))));
                runOnUiThread(() -> pending--);
                ui(() -> {
                    // Show what Android now has, not what was tapped
                    limits = now;
                    refresh();
                    List<String> refused = new ArrayList<>();
                    for (App a : apps) {
                        if (now.usageOff.contains(a.pkg) == on) refused.add(a.name);
                        else if (on) saved.unrestricted.remove(a.pkg);
                    }
                    if (!refused.isEmpty()) Toast.makeText(this, "Android didn't change " + String.join(", ", refused), Toast.LENGTH_LONG).show();
                    then.run();
                });
            } catch (Exception e) {
                runOnUiThread(() -> pending--);
                failed(e);
            }
        });
    }

    private void tapData(App a, boolean on) {
        if (on) saved.forgetData(a.uid, uids);
        saved.store(savedPrefs());
        changeData(a, on, false);
    }

    /** Opens Android's page for the app, flips the switch there and comes back. One of many moves on if a switch won't flip. */
    private void changeData(App a, boolean on, boolean many) {
        Log.i("Main", (flipping ? "Next: " : "Now: ") + a.pkg + " data " + on);
        if (flipping) { next = () -> changeData(a, on, false); return; }
        cameBack = leaving = false;
        flipping = true;
        if (!open(new Intent(Settings.ACTION_IGNORE_BACKGROUND_DATA_RESTRICTIONS_SETTINGS, Uri.fromParts("package", a.pkg, null)).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION))) {
            flipping = false;
            jobs.clear();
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
                if ((done || many) && !cameBack) {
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
                flippedAt = SystemClock.elapsedRealtime();
                if (read != null) limits = read;
                refresh();
                misses = flipped ? 0 : misses + 1;
                if (many && !flipped && !cameBack) skipped.add(a.name);
                // You came back early, or it isn't working
                if (cameBack || misses > 1 || read == null) jobs.clear();
                if (started) {
                    fresh = read != null;
                    if (read == null) { connected = false; connect(); }
                    runNext();
                    return;
                }
                // Still on Android's page, or not quite back yet. Coming back reads the setting again
                away = true;
                if (flipped || many) return;
                next = null;
                Toast.makeText(this, "Change Background data here, then go back", Toast.LENGTH_LONG).show();
            });
        });
    }

    private void runNext() {
        Runnable r = next;
        next = null;
        App a = r == null ? jobs.poll() : null;
        if (r != null) r.run();
        else if (a != null) {
            say((jobsOn ? "Turning on " : "Restoring ") + (jobsTotal - jobs.size()) + " of " + jobsTotal + ". Android's page opens for each app. To stop, go back.");
            changeData(a, jobsOn, true);
        } else {
            if (!skipped.isEmpty()) Toast.makeText(this, "Couldn't change " + String.join(", ", skipped), Toast.LENGTH_LONG).show();
            skipped.clear();
            check();
        }
    }

    private void failed(Exception e) {
        Log.w("Main", e);
        try { Adb.get(this).disconnect(); } catch (Exception ignored) { }
        ui(() -> {
            connected = false;
            jobs.clear();
            refresh();
            say("Lost the connection to Android.", "Reconnect", this::connect, "Pair again", this::pair);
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
        away = open(at(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS, "toggle_adb_wireless"));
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

    private void say(String text) { say(text, null, null); }

    private void say(String text, String button, Runnable tap) { say(text, button, tap, null, null); }

    private void say(String text, String button, Runnable tap, String second, Runnable tapSecond) {
        findViewById(R.id.card).setVisibility(text == null ? View.GONE : View.VISIBLE);
        message.setText(text);
        show(action, button, tap);
        show(other, second, tapSecond);
    }

    private static void show(Button b, String text, Runnable tap) {
        b.setVisibility(text == null ? View.GONE : View.VISIBLE);
        b.setText(text);
        b.setOnClickListener(v -> tap.run());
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
            boolean known = limits != null, always = known && limits.locked.contains(a.pkg), off = known && limits.usageOff.contains(a.pkg);
            // System parts share one ID, which Android does not let be limited
            set(v, R.id.data, R.id.data_unknown, a.name + ", background data", a.uid % 100_000 < Process.FIRST_APPLICATION_UID ? "Android won't limit data for system parts" : null,
                    known ? !limits.dataOff.contains(a.uid) : null, on -> tapData(a, on));
            // An app that needs to run can still be turned back on
            set(v, R.id.usage, R.id.usage_unknown, a.name + ", background usage", always || (vital.contains(a.pkg) && !off) ? "Android needs " + a.name + " to run in the background" : null,
                    known ? (Boolean) (always || !off) : usage(a), on -> tapUsage(a, on));
            return v;
        }

        /** Shows a dash instead of a switch while the setting is unknown. */
        private void set(View row, int id, int unknown, String label, String locked, Boolean on, java.util.function.Consumer<Boolean> changed) {
            Switch s = row.findViewById(id);
            boolean enabled = connected && locked == null;
            s.setOnCheckedChangeListener(null);
            s.setContentDescription(label);
            s.setEnabled(enabled);
            // So a tap on a greyed-out switch reaches the cell, which says why
            s.setClickable(enabled);
            s.setChecked(on != null && on);
            s.setVisibility(on == null ? View.INVISIBLE : View.VISIBLE);
            row.findViewById(unknown).setVisibility(on == null ? View.VISIBLE : View.GONE);
            s.setOnCheckedChangeListener((CompoundButton b, boolean now) -> changed.accept(now));
            // The whole cell works, so a near miss doesn't open App info
            View cell = (View) s.getParent();
            cell.setOnClickListener(c -> {
                if (enabled) s.toggle();
                else Toast.makeText(MainActivity.this, locked == null ? "Not connected to Android yet" : locked, Toast.LENGTH_SHORT).show();
            });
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
