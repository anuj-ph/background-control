package anujph.backgroundcontrol;

import android.Manifest;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Process;
import android.provider.Settings;
import android.service.quicksettings.TileService;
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
    private boolean started;
    private TextView message;
    private Button action, more;
    private EditText search;
    private CheckBox system;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.main);
        int dark = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        getWindow().getInsetsController().setSystemBarsAppearance(getResources().getConfiguration().isNightModeActive() ? 0 : dark, dark);
        message = findViewById(R.id.message);
        action = findViewById(R.id.action);
        more = findViewById(R.id.more);
        more.setOnClickListener(v -> open(new Intent(Settings.ACTION_DEVICE_INFO_SETTINGS)));
        search = findViewById(R.id.search);
        system = findViewById(R.id.system);
        ListView list = findViewById(R.id.list);
        list.setAdapter(rows);
        list.setOnItemClickListener((p, v, at, id) -> open(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", shown.get(at).pkg, null))));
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
        icons.execute(this::loadApps);
        connect();
    }

    @Override protected void onStop() {
        super.onStop();
        started = false;
        limits = null;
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
        runOnUiThread(() -> { all = found; filter(); });
    }

    private void filter() {
        String q = search.getText().toString().trim().toLowerCase(Locale.ROOT);
        shown = new ArrayList<>();
        for (App a : all)
            if ((system.isChecked() || !a.system) && (a.name.toLowerCase(Locale.ROOT).contains(q) || a.pkg.contains(q))) shown.add(a);
        findViewById(R.id.none).setVisibility(shown.isEmpty() && !all.isEmpty() ? View.VISIBLE : View.GONE);
        rows.notifyDataSetChanged();
    }

    private void connect() {
        if (!Adb.prefs(this).getBoolean("paired", false)) { setUp(); return; }
        if (!Adb.onWifi(this)) { say("Connect to Wi-Fi to change settings. Android only allows this over Wi-Fi.", "Try again", this::connect); return; }
        if (!Adb.debuggingOn(this) && !Adb.canSwitchDebugging(this)) { say("Turn on Wireless debugging in Developer options.", "Open settings", this::wirelessDebugging); return; }
        say("Connecting…", null, null);
        shell.execute(() -> {
            try {
                Adb adb = Adb.get(this);
                if (!adb.open(30_000)) {
                    ui(() -> say("Couldn't connect. If Android asks about wireless debugging, tick Always allow on this network, then Allow.", "Try again", this::connect));
                    return;
                }
                adb.takeOver();
                Limits now = Limits.parse(adb.run(Limits.read(USER)));
                ui(() -> { limits = now; say(null, null, null); rows.notifyDataSetChanged(); });
            } catch (AdbPairingRequiredException e) {
                Adb.prefs(this).edit().putBoolean("paired", false).apply();
                ui(this::setUp);
            } catch (Exception e) {
                failed(e);
            }
        });
    }

    private void change(String command) {
        shell.execute(() -> {
            try {
                Adb adb = Adb.get(this);
                String said = adb.run(command).trim();
                Limits now = Limits.parse(adb.run(Limits.read(USER)));
                if (!said.isEmpty()) Log.i("Main", said);
                // Show what Android now has, not what was tapped
                ui(() -> { limits = now; rows.notifyDataSetChanged(); });
            } catch (Exception e) {
                failed(e);
            }
        });
    }

    private void failed(Exception e) {
        Log.w("Main", e);
        try { Adb.get(this).disconnect(); } catch (Exception ignored) { }
        ui(() -> {
            limits = null;
            rows.notifyDataSetChanged();
            say("Lost the connection to Android.", "Reconnect", this::connect);
        });
    }

    private void ui(Runnable r) { runOnUiThread(() -> { if (started) r.run(); }); }

    /** Asks only for what is still missing. */
    private void setUp() {
        if (!Adb.onWifi(this)) { say("Connect to Wi-Fi to set up. Android only allows this over Wi-Fi.", "Try again", this::connect); return; }
        boolean canTurnOn = Adb.debuggingOn(this) || Adb.canSwitchDebugging(this);
        int n = 1;
        String steps = canTurnOn ? "" : n++ + ". Turn on Wireless debugging and tick Always allow on this network.\n";
        steps += n++ + ". Tap Pair device with pairing code.\n" + n + ". Type the code in the notification that pops up.";
        say("Pair once to use the switches. Tap Pair, then:\n\n" + steps, "Pair", this::pair);
        if (Settings.Global.getInt(getContentResolver(), Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 0) {
            message.append("\n\nAndroid says Developer options are off. If Pair doesn't open them, tap Build number 7 times in About phone.");
            more.setVisibility(View.VISIBLE);
        }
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

    /** Opens the Wireless debugging page, or Developer options scrolled to its row. */
    private void wirelessDebugging() {
        Bundle row = new Bundle();
        row.putString(":settings:fragment_args_key", "toggle_adb_wireless");
        Intent i = new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).putExtra(":settings:fragment_args_key", "toggle_adb_wireless").putExtra(":settings:show_fragment_args", row);
        try {
            // What its Quick Settings tile sends
            startActivity(new Intent(i).setAction(TileService.ACTION_QS_TILE_PREFERENCES)
                    .setClassName("com.android.settings", "com.android.settings.Settings$DevelopmentSettingsActivity")
                    .putExtra(Intent.EXTRA_COMPONENT_NAME, new ComponentName("com.android.settings", "com.android.settings.development.qstile.DevelopmentTiles$WirelessDebugging")));
        } catch (RuntimeException e) {
            open(i);
        }
    }

    private void open(Intent i) {
        try { startActivity(i); } catch (RuntimeException e) { Toast.makeText(this, "Couldn't open that screen", Toast.LENGTH_LONG).show(); }
    }

    private void say(String text, String button, Runnable tap) {
        findViewById(R.id.card).setVisibility(text == null ? View.GONE : View.VISIBLE);
        message.setText(text);
        action.setVisibility(button == null ? View.GONE : View.VISIBLE);
        action.setText(button);
        more.setVisibility(View.GONE);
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
            boolean ready = limits != null, locked = ready && limits.locked.contains(a.pkg);
            // System parts share one ID, which Android does not let be limited
            set(v.findViewById(R.id.data), a.name + ", background data", ready && a.uid % 100_000 >= Process.FIRST_APPLICATION_UID,
                    ready && !limits.dataOff.contains(a.uid), on -> change(Limits.data(a.uid, on)));
            set(v.findViewById(R.id.usage), a.name + ", background usage", ready && !locked,
                    ready && (locked || !limits.usageOff.contains(a.pkg)), on -> change(Limits.usage(a.pkg, USER, a.targetSdk, on)));
            return v;
        }

        private void set(Switch s, String label, boolean enabled, boolean on, java.util.function.Consumer<Boolean> changed) {
            s.setOnCheckedChangeListener(null);
            s.setContentDescription(label);
            s.setEnabled(enabled);
            s.setChecked(on);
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
