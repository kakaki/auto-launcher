package pl.kakaki.autolauncher;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.function.Consumer;

/**
 * Aktualizacje z wydań na GitHubie: sprawdza najnowsze wydanie (bez żadnych danych o urządzeniu),
 * a po potwierdzeniu pobiera APK i przekazuje je instalatorowi Androida (zgoda „Instalowanie
 * nieznanych aplikacji” dla Auto Launchera; Android i tak pyta o potwierdzenie instalacji).
 */
class Updater {
    static final String REPO = "kakaki/auto-launcher";
    private static final String API = "https://api.github.com/repos/" + REPO + "/releases/latest";
    private static final String ACTION = "pl.kakaki.autolauncher.INSTALL_STATUS";
    private static final Handler ui = new Handler(Looper.getMainLooper());

    static String currentVersion(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "0";
        }
    }

    /** -1 / 0 / 1 jak a < b, a == b, a > b; „v4.2” i „4.2.1” są porównywane po liczbach. */
    static int compare(String a, String b) {
        String[] x = a.replaceAll("[^0-9.]", "").split("\\."), y = b.replaceAll("[^0-9.]", "").split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int p = i < x.length && !x[i].isEmpty() ? Integer.parseInt(x[i]) : 0;
            int q = i < y.length && !y[i].isEmpty() ? Integer.parseInt(y[i]) : 0;
            if (p != q) return p < q ? -1 : 1;
        }
        return 0;
    }

    /** cb: {wersja, adres APK} gdy jest nowsza, {null, null} gdy aktualna, null przy błędzie sieci. */
    static void check(Context c, Consumer<String[]> cb) {
        new Thread(() -> {
            String[] out = null;
            try {
                JSONObject r = new JSONObject(new String(get(API, 8000), "UTF-8"));
                String tag = r.optString("tag_name");
                String apk = null;
                JSONArray as = r.optJSONArray("assets");
                for (int i = 0; as != null && i < as.length(); i++) {
                    String u = as.getJSONObject(i).optString("browser_download_url");
                    if (u.endsWith(".apk")) {
                        apk = u;
                        break;
                    }
                }
                out = apk != null && compare(tag, currentVersion(c)) > 0
                        ? new String[]{tag.replaceFirst("^v", ""), apk} : new String[]{null, null};
            } catch (Exception ignored) {
            }
            String[] o = out;
            ui.post(() -> cb.accept(o));
        }).start();
    }

    private static byte[] get(String url, int timeout) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(timeout);
        c.setReadTimeout(timeout);
        c.setRequestProperty("Accept", "application/vnd.github+json");
        c.setRequestProperty("User-Agent", "AutoLauncher");
        try (InputStream in = c.getInputStream()) {
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return bo.toByteArray();
        } finally {
            c.disconnect();
        }
    }

    /** Czy wolno nam przekazywać APK do instalatora; jeśli nie — otwiera ustawienie. */
    static boolean ensureInstallAccess(Activity act) {
        if (act.getPackageManager().canRequestPackageInstalls()) return true;
        try {
            act.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + act.getPackageName())));
        } catch (Exception ignored) {
        }
        return false;
    }

    /** Pobiera APK i otwiera systemowe potwierdzenie instalacji. onError na wątku UI. */
    static void install(Activity act, String url, Consumer<String> onError) {
        Context app = act.getApplicationContext();
        new Thread(() -> {
            try {
                byte[] apk = get(url, 30000);
                PackageInstaller pi = app.getPackageManager().getPackageInstaller();
                PackageInstaller.SessionParams sp = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                sp.setAppPackageName(app.getPackageName());
                int id = pi.createSession(sp);
                try (PackageInstaller.Session s = pi.openSession(id)) {
                    try (OutputStream o = s.openWrite("auto-launcher.apk", 0, apk.length)) {
                        o.write(apk);
                        s.fsync(o);
                    }
                    app.registerReceiver(new BroadcastReceiver() {
                        @Override
                        public void onReceive(Context c, Intent i) {
                            int st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
                            if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                                Intent confirm = i.getParcelableExtra(Intent.EXTRA_INTENT);
                                if (confirm != null) c.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                                return;
                            }
                            c.unregisterReceiver(this);
                            if (st != PackageInstaller.STATUS_SUCCESS) {
                                String m = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                                onError.accept(m != null ? m : "status " + st);
                            }
                        }
                    }, new IntentFilter(ACTION));
                    PendingIntent p = PendingIntent.getBroadcast(app, id,
                            new Intent(ACTION).setPackage(app.getPackageName()), PendingIntent.FLAG_MUTABLE);
                    s.commit(p.getIntentSender());
                }
            } catch (Exception e) {
                String m = e.getMessage() != null ? e.getMessage() : e.toString();
                ui.post(() -> onError.accept(m));
            }
        }).start();
    }
}
