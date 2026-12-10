package pl.ottocast.launcher;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.os.Environment;
import android.os.StatFs;
import android.os.SystemClock;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.GridView;
import android.widget.ProgressBar;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextClock;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Prosty launcher pod ekran auta (1920x720): zegar + skróty po lewej,
 * siatka wszystkich aplikacji po prawej. Bez zewnętrznych bibliotek.
 */
public class MainActivity extends Activity {

    private static final String PREFS = "launcher";
    private static final String KEY_FAVS = "favs";
    private static final String KEY_HIDDEN = "hidden";
    private static final String KEY_ORDER = "order";
    private static final String PLAY_STORE = "com.android.vending";

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final List<AppItem> all = new ArrayList<>();
    private final List<AppItem> shown = new ArrayList<>();
    private SharedPreferences prefs;
    private AppAdapter adapter;
    private TextView header;
    private ImageView hiddenToggle;
    private ImageView editToggle;
    private ImageView haBtn;
    private boolean showHidden = false;
    private boolean editMode = false;
    private int loadGen = 0;

    static class AppItem {
        String label;
        ComponentName cn;
        Drawable icon;
        long stamp;

        String key() {
            return cn.flattenToString();
        }
    }

    static class Holder {
        ImageView icon;
        TextView label;
        LinearLayout controls;
        TextView left, star, hide, right;
        int pos;
    }

    private WifiManager.WifiLock wifiLock;
    private GridView grid;
    private WidgetPanel widgets;
    private boolean showWidgets;
    private ImageView widgetBtn;
    private TextView ramText, diskText, sysText, wifiText;
    private ProgressBar ramBar, diskBar;
    private final Runnable statsTick = new Runnable() {
        @Override
        public void run() {
            updateStats();
            ui.postDelayed(this, 5000);
        }
    };
    private int tileH, iconPx;
    private float labelSp = 15;

    private final BroadcastReceiver pkgReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            loadApps();
        }
    };

    // ---------------------------------------------------------------- cykl życia

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        setContentView(buildUi());

        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_PACKAGE_ADDED);
        f.addAction(Intent.ACTION_PACKAGE_REMOVED);
        f.addAction(Intent.ACTION_PACKAGE_CHANGED);
        f.addAction(Intent.ACTION_PACKAGE_REPLACED);
        f.addDataScheme("package");
        registerReceiver(pkgReceiver, f);

        // Wi-Fi bez oszczędzania energii (niższy i stabilny ping) dopóki launcher żyje.
        try {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "AutoLauncher:wifi");
            wifiLock.setReferenceCounted(false);
            wifiLock.acquire();
        } catch (Exception ignored) {
        }

        showCached();   // natychmiast z pamięci podręcznej
        loadApps();     // w tle: sprawdź zmiany, doczytaj tylko nowe/zmienione
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Bez pełnego przeładowania — zmiany pakietów łapie pkgReceiver.
        // Tylko ulubione/ukryte mogły się zmienić w międzyczasie.
        if (!all.isEmpty()) refresh();
        ui.removeCallbacks(statsTick);
        ui.post(statsTick);
    }

    @Override
    protected void onPause() {
        ui.removeCallbacks(statsTick);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        unregisterReceiver(pkgReceiver);
        if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        // Jako ekran główny nie zamykamy się przyciskiem wstecz; w trybie edycji wychodzimy z niego.
        if (editMode) {
            editMode = false;
            refresh();
        }
    }

    // ---------------------------------------------------------------- UI

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private Drawable roundBg(int color, float radiusDp) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radiusDp));
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        mask.setCornerRadius(dp(radiusDp));
        return new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), shape, mask);
    }

    private TextView chip(String text, int color, View.OnClickListener click) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(Color.WHITE);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(18), dp(12), dp(18), dp(12));
        t.setBackground(roundBg(color, 18));
        t.setOnClickListener(click);
        return t;
    }

    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF0F1D31, 0xFF0A0F1A, 0xFF1C1030}));
        root.setPadding(dp(28), dp(20), dp(20), dp(20));

        // --- lewy panel: zegar, data, skróty
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setGravity(Gravity.TOP);
        LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(dp(236), ViewGroup.LayoutParams.MATCH_PARENT);
        leftLp.rightMargin = dp(20);
        root.addView(left, leftLp);

        TextClock time = new TextClock(this);
        time.setFormat24Hour("HH:mm");
        time.setFormat12Hour("HH:mm");
        time.setTextColor(Color.WHITE);
        time.setTextSize(TypedValue.COMPLEX_UNIT_SP, 60);
        time.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        time.setIncludeFontPadding(false);
        left.addView(time);

        TextClock date = new TextClock(this);
        date.setFormat24Hour("EEEE, d MMMM");
        date.setFormat12Hour("EEEE, d MMMM");
        date.setTextColor(0xB3FFFFFF);
        date.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        left.addView(date);

        Drawable playIcon = null;
        try {
            playIcon = getPackageManager().getApplicationIcon(PLAY_STORE);
        } catch (PackageManager.NameNotFoundException ignored) {
        }
        View[] quick = {
                quickTile(playIcon, false, "Sklep Play", v -> openPackage(PLAY_STORE)),
                quickTile(getDrawable(R.drawable.ic_wifi), true, "Wi-Fi", v -> openSettings(Settings.ACTION_WIFI_SETTINGS)),
                quickTile(getDrawable(R.drawable.ic_bluetooth), true, "Bluetooth", v -> openSettings(Settings.ACTION_BLUETOOTH_SETTINGS)),
                quickTile(getDrawable(R.drawable.ic_settings), true, "Ustawienia", v -> openSettings(Settings.ACTION_SETTINGS)),
        };
        LinearLayout row = null;
        for (int i = 0; i < quick.length; i++) {
            if (i % 2 == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                // rzędy skrótów rosną i wypełniają miejsce między zegarem a statystykami
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
                rlp.topMargin = dp(i == 0 ? 18 : 10);
                left.addView(row, rlp);
            }
            LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            if (i % 2 == 0) qlp.rightMargin = dp(10);
            row.addView(quick[i], qlp);
        }
        if (quick.length % 2 == 1) {
            row.addView(new View(this), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        }
        // mini statystyki pod skrótami, na całą szerokość
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(10);
        left.addView(statsTile(), slp);

        // --- prawy panel: nagłówek + siatka aplikacji
        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        root.addView(right, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        barLp.bottomMargin = dp(12);
        right.addView(bar, barLp);

        header = new TextView(this);
        header.setTextColor(Color.WHITE);
        header.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        header.setTypeface(Typeface.DEFAULT_BOLD);
        bar.addView(header, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        hiddenToggle = iconBtn(R.drawable.ic_eye, "Pokaż ukryte", v -> {
            showHidden = !showHidden;
            refresh();
        });
        bar.addView(hiddenToggle, iconLp());

        // ustawienia połączenia z Home Assistant (tylko w panelu widżetów)
        haBtn = iconBtn(R.drawable.ic_home_auto, "Połączenie z Home Assistant", v -> widgets.ha.openSettings());
        haBtn.setVisibility(View.GONE);
        bar.addView(haBtn, iconLp());

        editToggle = iconBtn(R.drawable.ic_edit, "Edytuj", v -> {
            editMode = !editMode;
            refresh();
        });
        bar.addView(editToggle, iconLp());

        // mała ikonka: wybór launchera (ekran główny)
        ImageView homeBtn = new ImageView(this);
        homeBtn.setImageDrawable(getDrawable(R.drawable.ic_apps));
        homeBtn.setImageTintList(ColorStateList.valueOf(Color.WHITE));
        homeBtn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        homeBtn.setPadding(dp(9), dp(9), dp(9), dp(9));
        homeBtn.setBackground(roundBg(0x26FFFFFF, 18));
        homeBtn.setContentDescription("Launcher");
        homeBtn.setOnClickListener(v -> openSettings(Settings.ACTION_HOME_SETTINGS));
        widgetBtn = new ImageView(this);
        widgetBtn.setImageDrawable(getDrawable(R.drawable.ic_widgets));
        widgetBtn.setImageTintList(ColorStateList.valueOf(Color.WHITE));
        widgetBtn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        widgetBtn.setPadding(dp(9), dp(9), dp(9), dp(9));
        widgetBtn.setBackground(roundBg(0x26FFFFFF, 18));
        widgetBtn.setContentDescription("Widżety");
        widgetBtn.setOnClickListener(v -> setWidgetsShown(!showWidgets));
        LinearLayout.LayoutParams wbLp = new LinearLayout.LayoutParams(dp(36), dp(36));
        wbLp.leftMargin = dp(10);
        bar.addView(widgetBtn, wbLp);

        LinearLayout.LayoutParams homeLp = new LinearLayout.LayoutParams(dp(36), dp(36));
        homeLp.leftMargin = dp(10);
        bar.addView(homeBtn, homeLp);

        grid = new GridView(this);
        grid.setNumColumns(6);
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setVerticalSpacing(dp(12));
        grid.setHorizontalSpacing(dp(12));
        grid.setSelector(new ColorDrawable(Color.TRANSPARENT));
        grid.setVerticalScrollBarEnabled(false);
        grid.setClipToPadding(false);
        grid.setPadding(0, 0, 0, 0);
        adapter = new AppAdapter();
        grid.setAdapter(adapter);
        grid.setOnItemClickListener((p, v, pos, id) -> {
            if (!editMode) launch(shown.get(pos));
        });
        grid.setOnItemLongClickListener((p, v, pos, id) -> {
            showMenu(v, shown.get(pos));
            return true;
        });
        right.addView(grid, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        widgets = new WidgetPanel(this, prefs);
        widgets.ha.onConfigChanged = this::refresh;
        widgets.view.setVisibility(View.GONE);
        right.addView(widgets.view, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        // Po zmianie rozmiaru siatki przelicz kafelki.
        grid.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l != or - ol || b - t != ob - ot) v.post(this::fitTiles);
        });

        return root;
    }

    /** Kafelek szybkiego dostępu: ikona nad podpisem. */
    // ---------------------------------------------------------------- statystyki

    private View statsTile() {
        LinearLayout t = new LinearLayout(this);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setPadding(dp(14), dp(10), dp(14), dp(8));
        t.setBackground(roundBg(0x1FFFFFFF, 16));
        t.setOnClickListener(v -> openSettings(Settings.ACTION_INTERNAL_STORAGE_SETTINGS));
        ramText = statLabel(t);
        ramBar = statBar(t, 0xFF4FC3F7);
        diskText = statLabel(t);
        diskBar = statBar(t, 0xFF81C784);
        sysText = statLabel(t);
        wifiText = statLabel(t);
        ((LinearLayout.LayoutParams) wifiText.getLayoutParams()).topMargin = dp(5);
        return t;
    }

    private TextView statLabel(LinearLayout parent) {
        TextView tv = new TextView(this);
        tv.setTextColor(0xD9FFFFFF);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tv.setSingleLine(true);
        tv.setIncludeFontPadding(false);
        parent.addView(tv);
        return tv;
    }

    private ProgressBar statBar(LinearLayout parent, int color) {
        ProgressBar pb = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        pb.setMax(1000);
        pb.setProgressTintList(ColorStateList.valueOf(color));
        pb.setProgressBackgroundTintList(ColorStateList.valueOf(0x40FFFFFF));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(5));
        lp.topMargin = dp(4);
        lp.bottomMargin = dp(6);
        parent.addView(pb, lp);
        return pb;
    }

    private static String gb(long bytes) {
        return String.format(java.util.Locale.getDefault(), "%.1f", bytes / 1073741824.0);
    }

    /** Temperatura CPU w °C albo -1, gdy system nie pozwala jej odczytać. */
    private static int cpuTemp() {
        String[] paths = {"/sys/class/thermal/thermal_zone0/temp", "/sys/devices/virtual/thermal/thermal_zone0/temp"};
        for (String p : paths) {
            try (BufferedReader r = new BufferedReader(new java.io.FileReader(p))) {
                long v = Long.parseLong(r.readLine().trim());
                return (int) (v > 1000 ? v / 1000 : v);
            } catch (Exception ignored) {
            }
        }
        return -1;
    }

    private static String uptime() {
        long m = SystemClock.elapsedRealtime() / 60000;
        long d = m / 1440, h = (m / 60) % 24, mm = m % 60;
        if (d > 0) return d + " d " + h + " h";
        if (h > 0) return h + " h " + mm + " min";
        return mm + " min";
    }

    private void updateStats() {
        if (ramText == null) return;
        int t = cpuTemp();
        String sys = (t >= 0 ? "CPU " + t + "°C   " : "") + "Praca " + uptime();
        sysText.setText(sys);
        sysText.setTextColor(t >= 80 ? 0xFFFF7043 : t >= 70 ? 0xFFFFD54F : 0xD9FFFFFF);
        try {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            android.net.wifi.WifiInfo wi = wm.isWifiEnabled() ? wm.getConnectionInfo() : null;
            if (wi == null || wi.getNetworkId() == -1) {
                wifiText.setText("Wi-Fi  brak połączenia");
            } else {
                String ssid = wi.getSSID();
                if (ssid == null || ssid.contains("unknown")) ssid = "połączono";
                ssid = ssid.replace("\"", "");
                int lvl = WifiManager.calculateSignalLevel(wi.getRssi(), 5); // 0..4
                String bars = "▂▄▆█".substring(0, Math.max(1, lvl));
                wifiText.setText("Wi-Fi  " + ssid + "  " + bars + "  " + wi.getRssi() + " dBm");
            }
        } catch (Exception e) {
            wifiText.setText("Wi-Fi  –");
        }
        try {
            ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            long used = mi.totalMem - mi.availMem;
            ramText.setText("RAM  wolne " + gb(mi.availMem) + " / " + gb(mi.totalMem) + " GB");
            ramBar.setProgress((int) (used * 1000 / Math.max(1, mi.totalMem)));
        } catch (Exception ignored) {
        }
        try {
            StatFs fs = new StatFs(Environment.getDataDirectory().getPath());
            long total = fs.getTotalBytes(), free = fs.getAvailableBytes();
            diskText.setText("Dysk  wolne " + gb(free) + " / " + gb(total) + " GB");
            diskBar.setProgress((int) ((total - free) * 1000 / Math.max(1, total)));
        } catch (Exception ignored) {
        }
    }

    private View quickTile(Drawable icon, boolean tint, String text, View.OnClickListener click) {
        LinearLayout t = new LinearLayout(this);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setGravity(Gravity.CENTER);
        t.setBackground(roundBg(0x26FFFFFF, 16));
        t.setOnClickListener(click);
        ImageView iv = new ImageView(this);
        if (icon != null) {
            icon = icon.mutate();
            if (tint) icon.setTint(Color.WHITE);
            iv.setImageDrawable(icon);
        }
        t.addView(iv, new LinearLayout.LayoutParams(dp(26), dp(26)));
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(4);
        t.addView(tv, lp);
        return t;
    }

    /** Mały przycisk w pasku edycji kafelka. */
    private TextView ctrl(LinearLayout row, String text, View.OnClickListener click) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(Color.WHITE);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        t.setGravity(Gravity.CENTER);
        t.setBackground(roundBg(0x33FFFFFF, 10));
        t.setOnClickListener(click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        lp.leftMargin = dp(2);
        lp.rightMargin = dp(2);
        row.addView(t, lp);
        return t;
    }

    private void addChip(LinearLayout row, View chip) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(10);
        row.addView(chip, lp);
    }

    // ---------------------------------------------------------------- dane

    // ---------------------------------------------------------------- pamięć podręczna
    // Lista aplikacji: cacheDir/apps.tsv (klucz \t etykieta \t znacznik_wersji),
    // ikony: cacheDir/icons/<klucz>_<znacznik>.png. Dzięki temu po starcie siatka
    // pojawia się od razu, a w tle doczytujemy tylko to, co się zmieniło.

    private static final int ICON_PX = 96;

    private File iconDir() {
        File d = new File(getCacheDir(), "icons");
        if (!d.isDirectory()) d.mkdirs();
        return d;
    }

    private File iconFile(String key, long stamp) {
        return new File(iconDir(), key.replace('/', '_') + "_" + stamp + ".png");
    }

    /** Synchronicznie wczytuje listę z pamięci podręcznej (kilkadziesiąt małych PNG — milisekundy). */
    private boolean showCached() {
        File f = new File(getCacheDir(), "apps.tsv");
        if (!f.isFile()) return false;
        List<AppItem> list = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                String[] p = line.split("\t", 3);
                if (p.length < 3) continue;
                ComponentName cn = ComponentName.unflattenFromString(p[0]);
                if (cn == null) continue;
                Bitmap bmp = BitmapFactory.decodeFile(iconFile(p[0], Long.parseLong(p[2])).getPath());
                if (bmp == null) return false; // niepełna pamięć — poczekaj na pełne ładowanie
                AppItem a = new AppItem();
                a.cn = cn;
                a.label = p[1];
                a.stamp = Long.parseLong(p[2]);
                a.icon = new BitmapDrawable(getResources(), bmp);
                list.add(a);
            }
        } catch (Exception e) {
            return false;
        }
        if (list.isEmpty()) return false;
        all.clear();
        all.addAll(list);
        refresh();
        return true;
    }

    private void saveCache(List<AppItem> list) {
        StringBuilder sb = new StringBuilder();
        Set<String> keep = new HashSet<>();
        for (AppItem a : list) {
            sb.append(a.key()).append('\t').append(a.label.replace('\t', ' ').replace('\n', ' '))
                    .append('\t').append(a.stamp).append('\n');
            keep.add(iconFile(a.key(), a.stamp).getName());
        }
        File tmp = new File(getCacheDir(), "apps.tsv.tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            return;
        }
        tmp.renameTo(new File(getCacheDir(), "apps.tsv"));
        File[] old = iconDir().listFiles();
        if (old != null) for (File o : old) if (!keep.contains(o.getName())) o.delete();
    }

    private Drawable renderIcon(Drawable src, File target) {
        Bitmap bmp = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        src.setBounds(0, 0, ICON_PX, ICON_PX);
        src.draw(c);
        try (FileOutputStream out = new FileOutputStream(target)) {
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out);
        } catch (Exception ignored) {
        }
        return new BitmapDrawable(getResources(), bmp);
    }

    private void loadApps() {
        final int gen = ++loadGen;
        final String self = getPackageName();
        // Co już mamy w pamięci (z cache albo poprzedniego ładowania) — klucz -> element.
        final java.util.Map<String, AppItem> known = new java.util.HashMap<>();
        for (AppItem a : all) known.put(a.key(), a);
        new Thread(() -> {
            PackageManager pm = getPackageManager();
            List<AppItem> list = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            boolean changed = false;
            for (String category : new String[]{Intent.CATEGORY_LAUNCHER, Intent.CATEGORY_LEANBACK_LAUNCHER}) {
                Intent q = new Intent(Intent.ACTION_MAIN).addCategory(category);
                for (ResolveInfo ri : pm.queryIntentActivities(q, 0)) {
                    String pkg = ri.activityInfo.packageName;
                    if (self.equals(pkg)) continue;
                    // Ta sama aplikacja z dwóch kategorii -> pokaż raz.
                    if (category.equals(Intent.CATEGORY_LEANBACK_LAUNCHER) && seen.contains(pkg)) continue;
                    ComponentName cn = new ComponentName(pkg, ri.activityInfo.name);
                    String key = cn.flattenToString();
                    if (containsKey(list, key)) continue;
                    seen.add(pkg);
                    long stamp;
                    try {
                        stamp = pm.getPackageInfo(pkg, 0).lastUpdateTime;
                    } catch (PackageManager.NameNotFoundException e) {
                        continue;
                    }
                    AppItem prev = known.get(key);
                    if (prev != null && prev.stamp == stamp && prev.icon != null) {
                        list.add(prev); // bez zmian — nic nie doczytujemy
                        continue;
                    }
                    changed = true;
                    AppItem a = new AppItem();
                    a.cn = cn;
                    a.stamp = stamp;
                    CharSequence l = ri.loadLabel(pm);
                    a.label = TextUtils.isEmpty(l) ? pkg : l.toString().trim();
                    File cached = iconFile(key, stamp);
                    Bitmap bmp = cached.isFile() ? BitmapFactory.decodeFile(cached.getPath()) : null;
                    a.icon = bmp != null ? new BitmapDrawable(getResources(), bmp) : renderIcon(ri.loadIcon(pm), cached);
                    list.add(a);
                }
            }
            if (list.size() != known.size()) changed = true;
            final Collator col = Collator.getInstance();
            list.sort((x, y) -> col.compare(x.label, y.label));
            if (changed) saveCache(list);
            final boolean apply = changed;
            ui.post(() -> {
                if (gen != loadGen || !apply) return;
                all.clear();
                all.addAll(list);
                refresh();
            });
        }).start();
    }

    private static boolean containsKey(List<AppItem> list, String key) {
        for (AppItem a : list) if (a.key().equals(key)) return true;
        return false;
    }

    private List<String> favList() {
        String raw = prefs.getString(KEY_FAVS, null);
        if (raw == null) {
            // Domyślnie Sklep Play na początku listy.
            List<String> d = new ArrayList<>();
            for (AppItem a : all) if (PLAY_STORE.equals(a.cn.getPackageName())) d.add(a.key());
            return d;
        }
        List<String> out = new ArrayList<>();
        if (!raw.isEmpty()) out.addAll(Arrays.asList(raw.split("\n")));
        return out;
    }

    private void saveFavs(List<String> favs) {
        prefs.edit().putString(KEY_FAVS, TextUtils.join("\n", favs)).apply();
    }

    private Set<String> hidden() {
        return new HashSet<>(prefs.getStringSet(KEY_HIDDEN, new HashSet<>()));
    }

    private List<String> orderList() {
        String raw = prefs.getString(KEY_ORDER, "");
        List<String> out = new ArrayList<>();
        if (!raw.isEmpty()) out.addAll(Arrays.asList(raw.split("\n")));
        return out;
    }

    /**
     * Dobiera liczbę kolumn i wielkość kafelków tak, żeby przy małej liczbie
     * aplikacji wypełniły cały panel (duże ikony), a przy dużej — przewijana siatka 6 kolumn.
     */
    private void fitTiles() {
        if (grid == null) return;
        int n = shown.size();
        int w = grid.getWidth(), h = grid.getHeight() - grid.getPaddingBottom();
        int sp = dp(12);
        int cols = 6, th = dp(132);
        if (!editMode && n > 0 && w > 0 && h > 0) {
            int best = -1;
            for (int c = 3; c <= 6; c++) {
                int rows = (n + c - 1) / c;
                int tw = (w - (c - 1) * sp) / c;
                int tH = (h - (rows - 1) * sp) / rows;
                if (tH < dp(132)) continue;              // nie mieści się bez przewijania
                tH = Math.min(tH, (int) (tw * 1.1f));    // bez przesadnie wysokich kafelków
                int score = Math.min(tw, tH);
                if (score > best) { best = score; cols = c; th = tH; }
            }
        }
        int icon = editMode ? dp(40) : Math.max(dp(60), Math.min(dp(140), (int) (th * 0.52f)));
        float lsp = th >= dp(200) ? 19 : th >= dp(160) ? 17 : 15;
        boolean changed = grid.getNumColumns() != cols || tileH != th || iconPx != icon || labelSp != lsp;
        tileH = th;
        iconPx = icon;
        labelSp = lsp;
        if (grid.getNumColumns() != cols) grid.setNumColumns(cols);
        if (changed && adapter != null) {
            grid.setAdapter(adapter); // odtwórz widoki z nowymi rozmiarami
        }
    }

    private ImageView iconBtn(int icon, String desc, View.OnClickListener click) {
        ImageView b = new ImageView(this);
        b.setImageDrawable(getDrawable(icon));
        b.setImageTintList(ColorStateList.valueOf(Color.WHITE));
        b.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        b.setPadding(dp(9), dp(9), dp(9), dp(9));
        b.setBackground(roundBg(0x26FFFFFF, 18));
        b.setContentDescription(desc);
        b.setOnClickListener(click);
        return b;
    }

    private LinearLayout.LayoutParams iconLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(36), dp(36));
        lp.leftMargin = dp(10);
        return lp;
    }

    private void setWidgetsShown(boolean on) {
        showWidgets = on;
        if (on && editMode) editMode = false;
        widgets.setEditing(false);
        grid.setVisibility(on ? View.GONE : View.VISIBLE);
        widgets.view.setVisibility(on ? View.VISIBLE : View.GONE);
        hiddenToggle.setVisibility(on ? View.GONE : View.VISIBLE);
        widgetBtn.setBackground(roundBg(on ? 0xFF2E7D32 : 0x26FFFFFF, 18));
        refresh();
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (widgets != null) widgets.start();
    }

    @Override
    protected void onStop() {
        if (widgets != null) widgets.stop();
        super.onStop();
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if (widgets != null && widgets.onResult(req, res, data)) return;
        super.onActivityResult(req, res, data);
    }

    private void refresh() {
        List<String> favs = favList();
        Set<String> hid = hidden();
        final List<String> order = orderList();
        boolean showHid = showHidden || editMode;
        shown.clear();
        for (String f : favs) {
            for (AppItem a : all) {
                if (a.key().equals(f) && (showHid || !hid.contains(f))) shown.add(a);
            }
        }
        int hiddenCount = 0;
        List<AppItem> rest = new ArrayList<>();
        for (AppItem a : all) {
            String k = a.key();
            if (hid.contains(k)) hiddenCount++;
            if (favs.contains(k)) continue;
            if (!showHid && hid.contains(k)) continue;
            rest.add(a);
        }
        // "all" jest alfabetycznie; sortowanie stabilne -> aplikacje bez ustalonej pozycji zostają alfabetycznie na końcu.
        rest.sort((x, y) -> Integer.compare(orderIndex(order, x), orderIndex(order, y)));
        shown.addAll(rest);
        fitTiles();

        haBtn.setVisibility(showWidgets && editMode ? View.VISIBLE : View.GONE);
        if (showWidgets) {
            boolean ok = widgets.ha.configured();
            haBtn.setBackground(roundBg(ok ? 0xFF18BCF2 : 0xFFB26A00, 18)); // niebieski jak HA; pomarańczowy = brak ustawień
            haBtn.setContentDescription(ok ? "Połączenie z Home Assistant" : "Ustaw połączenie z Home Assistant");
            widgets.setEditing(editMode);
            editToggle.setImageDrawable(getDrawable(editMode ? R.drawable.ic_check : R.drawable.ic_edit));
            editToggle.setBackground(roundBg(editMode ? 0xFF1E7D4F : 0x26FFFFFF, 18));
            header.setText(editMode ? "Widżety · edycja (✕ usuwa)" : "Widżety");
            header.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
            return;
        }
        header.setText(editMode
                ? "Edycja: ◀ ▶ kolejność · ★ ulubione · 👁 ukryj"
                : "Aplikacje  ·  " + (all.size() - hiddenCount));
        header.setTextSize(TypedValue.COMPLEX_UNIT_SP, editMode ? 17 : 22);
        hiddenToggle.setVisibility(!editMode && (hiddenCount > 0 || showHidden) ? View.VISIBLE : View.GONE);
        hiddenToggle.setImageDrawable(getDrawable(showHidden ? R.drawable.ic_eye_off : R.drawable.ic_eye));
        hiddenToggle.setContentDescription(showHidden ? "Schowaj ukryte" : "Pokaż ukryte (" + hiddenCount + ")");
        hiddenToggle.setBackground(roundBg(showHidden ? 0xFF1E7D4F : 0x26FFFFFF, 18));
        editToggle.setImageDrawable(getDrawable(editMode ? R.drawable.ic_check : R.drawable.ic_edit));
        editToggle.setContentDescription(editMode ? "Gotowe" : "Edytuj");
        editToggle.setBackground(roundBg(editMode ? 0xFF1E7D4F : 0x26FFFFFF, 18));
        adapter.notifyDataSetChanged();
    }

    private static int orderIndex(List<String> order, AppItem a) {
        int i = order.indexOf(a.key());
        return i < 0 ? Integer.MAX_VALUE : i;
    }

    /** Zamienia kafelek z sąsiadem (dir = -1 / +1) w obrębie tej samej sekcji. */
    private void move(int pos, int dir) {
        int to = pos + dir;
        if (pos < 0 || to < 0 || pos >= shown.size() || to >= shown.size()) return;
        List<String> favs = favList();
        String a = shown.get(pos).key();
        String b = shown.get(to).key();
        boolean fa = favs.contains(a);
        if (fa != favs.contains(b)) {
            Toast.makeText(this, fa ? "Początek listy: same ulubione" : "Ulubione są zawsze na początku",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        if (fa) {
            Collections.swap(favs, favs.indexOf(a), favs.indexOf(b));
            saveFavs(favs);
        } else {
            List<String> ord = new ArrayList<>();
            for (AppItem x : shown) if (!favs.contains(x.key())) ord.add(x.key());
            Collections.swap(ord, ord.indexOf(a), ord.indexOf(b));
            prefs.edit().putString(KEY_ORDER, TextUtils.join("\n", ord)).apply();
        }
        refresh();
    }

    private void toggleFav(String k) {
        List<String> f = favList();
        if (f.contains(k)) f.remove(k);
        else f.add(k);
        saveFavs(f);
        refresh();
    }

    private void toggleHidden(String k) {
        Set<String> h = hidden();
        if (h.contains(k)) h.remove(k);
        else h.add(k);
        prefs.edit().putStringSet(KEY_HIDDEN, h).apply();
        refresh();
    }

    // ---------------------------------------------------------------- akcje

    private void launch(AppItem a) {
        Intent i = new Intent(Intent.ACTION_MAIN)
                .setComponent(a.cn)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        try {
            startActivity(i);
        } catch (Exception e) {
            Toast.makeText(this, "Nie można uruchomić: " + a.label, Toast.LENGTH_SHORT).show();
        }
    }

    private void openPackage(String pkg) {
        Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
        if (i == null) {
            Toast.makeText(this, "Brak aplikacji: " + pkg, Toast.LENGTH_SHORT).show();
            return;
        }
        startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    private void openSettings(String action) {
        try {
            startActivity(new Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Exception ignored) {
                Toast.makeText(this, "Ustawienia niedostępne", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void showMenu(View anchor, AppItem a) {
        final String k = a.key();
        final boolean fav = favList().contains(k);
        final boolean hid = hidden().contains(k);
        PopupMenu m = new PopupMenu(this, anchor);
        m.getMenu().add(0, 1, 0, fav ? "Usuń z ulubionych" : "Dodaj do ulubionych");
        m.getMenu().add(0, 2, 1, hid ? "Pokaż na liście" : "Ukryj");
        m.getMenu().add(0, 3, 2, "Informacje o aplikacji");
        m.getMenu().add(0, 4, 3, "Edytuj układ");
        m.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1:
                    toggleFav(k);
                    break;
                case 2:
                    toggleHidden(k);
                    break;
                case 3:
                    startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", a.cn.getPackageName(), null))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    break;
                case 4:
                    editMode = true;
                    refresh();
                    break;
            }
            return true;
        });
        m.show();
    }

    // ---------------------------------------------------------------- adapter

    private class AppAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return shown.size();
        }

        @Override
        public Object getItem(int pos) {
            return shown.get(pos);
        }

        @Override
        public long getItemId(int pos) {
            return pos;
        }

        @Override
        public View getView(int pos, View convert, ViewGroup parent) {
            LinearLayout tile;
            Holder h;
            if (convert == null) {
                tile = new LinearLayout(MainActivity.this);
                tile.setOrientation(LinearLayout.VERTICAL);
                tile.setGravity(Gravity.CENTER);
                tile.setPadding(dp(8), dp(12), dp(8), dp(8));
                tile.setBackground(roundBg(0x1FFFFFFF, 22));
                tile.setLayoutParams(new AbsListView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, tileH > 0 ? tileH : dp(132)));
                final Holder nh = new Holder();
                h = nh;
                h.icon = new ImageView(MainActivity.this);
                tile.addView(h.icon, new LinearLayout.LayoutParams(dp(60), dp(60)));
                h.label = new TextView(MainActivity.this);
                h.label.setTextColor(Color.WHITE);
                h.label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
                h.label.setGravity(Gravity.CENTER);
                h.label.setSingleLine(true);
                h.label.setEllipsize(TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.topMargin = dp(8);
                tile.addView(h.label, lp);

                h.controls = new LinearLayout(MainActivity.this);
                h.controls.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(34));
                clp.topMargin = dp(6);
                tile.addView(h.controls, clp);
                h.left = ctrl(h.controls, "◀", v -> move(nh.pos, -1));
                h.star = ctrl(h.controls, "☆", v -> toggleFav(shown.get(nh.pos).key()));
                h.hide = ctrl(h.controls, "👁", v -> toggleHidden(shown.get(nh.pos).key()));
                h.right = ctrl(h.controls, "▶", v -> move(nh.pos, +1));
                tile.setTag(h);
            } else {
                tile = (LinearLayout) convert;
                h = (Holder) tile.getTag();
            }
            h.pos = pos;
            AppItem a = shown.get(pos);
            String k = a.key();
            boolean fav = favList().contains(k);
            boolean hid = hidden().contains(k);
            h.icon.setImageDrawable(a.icon);
            int iconSize = iconPx > 0 ? iconPx : dp(editMode ? 40 : 60);
            int wantH = tileH > 0 ? tileH : dp(132);
            ViewGroup.LayoutParams tlp = tile.getLayoutParams();
            if (tlp != null && tlp.height != wantH) {
                tlp.height = wantH;
                tile.setLayoutParams(tlp);
            }
            h.label.setTextSize(TypedValue.COMPLEX_UNIT_SP, labelSp);
            ViewGroup.LayoutParams ilp = h.icon.getLayoutParams();
            if (ilp.width != iconSize) {
                ilp.width = iconSize;
                ilp.height = iconSize;
                h.icon.setLayoutParams(ilp);
            }
            h.label.setText((fav && !editMode ? "★ " : "") + a.label);
            h.controls.setVisibility(editMode ? View.VISIBLE : View.GONE);
            if (editMode) {
                h.star.setText(fav ? "★" : "☆");
                h.star.setTextColor(fav ? 0xFFFFD54F : Color.WHITE);
                h.hide.setText(hid ? "🚫" : "👁");
            }
            tile.setAlpha(hid ? 0.4f : 1f);
            return tile;
        }
    }
}
