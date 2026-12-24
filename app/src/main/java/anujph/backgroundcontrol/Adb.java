package anujph.backgroundcontrol;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.provider.Settings;

import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import io.github.muntashirakon.adb.AbsAdbConnectionManager;
import io.github.muntashirakon.adb.AdbPairingRequiredException;
import io.github.muntashirakon.adb.AdbStream;
import io.github.muntashirakon.adb.android.AdbMdns;

/** Runs shell commands on this phone through its own Wireless debugging. */
final class Adb extends AbsAdbConnectionManager {
    private static final String WIFI = "adb_wifi_enabled", END = "@@END";
    private static Adb instance;

    private final Context app;
    private final PrivateKey key;
    private final Certificate cert;

    static synchronized Adb get(Context c) throws Exception {
        if (instance == null) instance = new Adb(c.getApplicationContext());
        return instance;
    }

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("adb", Context.MODE_PRIVATE); }

    private Adb(Context c) throws Exception {
        app = c;
        setApi(Build.VERSION.SDK_INT);
        setTimeout(10, TimeUnit.SECONDS);
        File keyFile = new File(c.getFilesDir(), "adb.key"), certFile = new File(c.getFilesDir(), "adb.crt");
        if (!keyFile.exists() || !certFile.exists()) {
            KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
            g.initialize(2048);
            KeyPair pair = g.generateKeyPair();
            X500Name name = new X500Name("CN=Background Control");
            long now = System.currentTimeMillis();
            Certificate made = new JcaX509CertificateConverter().getCertificate(new JcaX509v3CertificateBuilder(name, BigInteger.valueOf(now),
                    new Date(now - 86_400_000L), new Date(now + 30 * 365 * 86_400_000L), name, pair.getPublic())
                    .build(new JcaContentSignerBuilder("SHA256withRSA").build(pair.getPrivate())));
            Files.write(certFile.toPath(), made.getEncoded());
            Files.write(keyFile.toPath(), pair.getPrivate().getEncoded());
        }
        key = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(Files.readAllBytes(keyFile.toPath())));
        cert = CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(Files.readAllBytes(certFile.toPath())));
    }

    @Override protected PrivateKey getPrivateKey() { return key; }
    @Override protected Certificate getCertificate() { return cert; }
    @Override protected String getDeviceName() { return "Background Control"; }

    static boolean debuggingOn(Context c) { return Settings.Global.getInt(c.getContentResolver(), WIFI, 0) == 1; }

    static boolean canSwitchDebugging(Context c) {
        return c.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED;
    }

    static boolean onWifi(Context c) {
        ConnectivityManager m = c.getSystemService(ConnectivityManager.class);
        for (Network n : m.getAllNetworks()) {
            NetworkCapabilities can = m.getNetworkCapabilities(n);
            if (can != null && can.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return true;
        }
        return false;
    }

    /** Turns Wireless debugging on if needed and connects. False if it could not connect in time. */
    boolean open(long millis) throws AdbPairingRequiredException, InterruptedException {
        if (isConnected()) return true;
        if (!debuggingOn(app) && canSwitchDebugging(app)) {
            Settings.Global.putInt(app.getContentResolver(), WIFI, 1);
            prefs(app).edit().putBoolean("ours", true).apply();
        }
        long end = System.currentTimeMillis() + millis;
        while (System.currentTimeMillis() < end) {
            LinkedBlockingQueue<Integer> ports = new LinkedBlockingQueue<>();
            AdbMdns find = new AdbMdns(app, AdbMdns.SERVICE_TYPE_TLS_CONNECT, (host, port) -> { if (port > 0) ports.add(port); });
            find.start();
            Integer port;
            try { port = ports.poll(5, TimeUnit.SECONDS); } finally { find.stop(); }
            if (port == null) continue;
            if (reach(port)) return true;
            // Some versions go on announcing the last port for minutes, so look for the new one
            for (int other : openPorts()) if (other != port && System.currentTimeMillis() < end && reach(other)) return true;
            Thread.sleep(500);
        }
        return false;
    }

    private boolean reach(int port) throws AdbPairingRequiredException, InterruptedException {
        try {
            return connect("127.0.0.1", port) || isConnected();
        } catch (IOException e) {
            android.util.Log.w("Adb", "Could not connect to " + port);
            return false;
        }
    }

    /** Ports open on this phone, in the range Android picks from. */
    private static List<Integer> openPorts() throws InterruptedException {
        List<Integer> open = Collections.synchronizedList(new ArrayList<>());
        ExecutorService pool = Executors.newFixedThreadPool(8);
        for (int from = 30_000; from < 61_000; from += 1000) {
            int first = from;
            pool.execute(() -> {
                for (int p = first; p < first + 1000; p++) {
                    try (Socket s = new Socket()) {
                        s.connect(new InetSocketAddress("127.0.0.1", p), 200);
                        open.add(p);
                    } catch (IOException closed) { }
                }
            });
        }
        pool.shutdown();
        pool.awaitTermination(15, TimeUnit.SECONDS);
        android.util.Log.w("Adb", "Open ports: " + open);
        return new ArrayList<>(open);
    }

    /** After the first connection the app may switch Wireless debugging itself, so it is only on while in use. */
    void takeOver() throws IOException, InterruptedException {
        if (canSwitchDebugging(app)) return;
        run("pm grant " + app.getPackageName() + " android.permission.WRITE_SECURE_SETTINGS");
        prefs(app).edit().putBoolean("ours", canSwitchDebugging(app)).apply();
    }

    void shut() {
        try { disconnect(); } catch (IOException ignored) { }
        if (prefs(app).getBoolean("ours", false) && canSwitchDebugging(app)) {
            Settings.Global.putInt(app.getContentResolver(), WIFI, 0);
            prefs(app).edit().remove("ours").apply();
        }
    }

    String run(String command) throws IOException, InterruptedException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (AdbStream stream = openStream("shell:" + command + "; echo " + END); InputStream in = stream.openInputStream()) {
            byte[] b = new byte[8192];
            // The end mark tells a full answer from a dropped connection
            while (true) {
                int n = in.read(b, 0, b.length);
                if (n < 0) throw new IOException("Connection dropped");
                out.write(b, 0, n);
                String s = out.toString(StandardCharsets.UTF_8.name());
                int end = s.indexOf(END);
                if (end >= 0) return s.substring(0, end);
            }
        }
    }
}
