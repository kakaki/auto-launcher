package pl.kakaki.autolauncher;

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
public class MainActivity extends Activity implements DrivePanel.Host, NotifService.Listener, Assist.Host {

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
    private ImageView paletteBtn; // ustawienia (w trybie edycji)
    private ImageView driveBtn;
    private ImageView recentsBtn;
    private ImageView micBtn;
    private Assist assist;
    private View saver;
    private long lastTouch = System.currentTimeMillis();
    private long lastHealthWarn;
    /** panel jazdy otwarty automatycznie po wyjeździe z domu */
    private boolean autoDriveOn;
    /** wiersz pod pogodą: stan domu i najbliższe wydarzenie z kalendarza */
    private LinearLayout infoRow;
    private TextView homeText, calText;
    private List<org.json.JSONObject> calEvents;
    private boolean leaveChecked;
    private RecentsPanel recents;
    /** widoczny panel: 0 = aplikacje, 1 = widżety, 2 = jazda, 3 = ostatnie aplikacje */
    private int panel;
    private DrivePanel drive;
    private MediaCard media;
    private TextView weatherText;
    private View statsView;
    private LinearLayout banners;
    private boolean tall;
    private boolean nightApplied;
    private int ticks;
    private View arrivalBanner;
    private static final int REQ_EXPORT = 201, REQ_IMPORT = 202;
    private Themes.Theme theme;
    private boolean showHidden = false;
    private boolean editMode = false;
    private int loadGen = 0;

    static class AppItem {
        String label;
        ComponentName cn;
        Drawable icon;
        long stamp;
        /** folder zamiast aplikacji: identyfikator i aplikacje w środku */
        String folder;
        List<AppItem> members;

        String key() {
            return folder != null ? "folder:" + folder : cn.flattenToString();
        }
    }

    static class Holder {
        ImageView icon;
        TextView label;
        LinearLayout controls;
        ImageView star, hide;
        int pos;
    }

    private WifiManager.WifiLock wifiLock;
    private GridView grid;
    private WidgetPanel widgets;
    private boolean showWidgets; // = panel == 1
    private ImageView widgetBtn;
    private TextView ramText, diskText, sysText, wifiText;
    private ProgressBar ramBar, diskBar;
    private final Runnable statsTick = new Runnable() {
        @Override
        public void run() {
            updateStats();
            if (isNight() != nightApplied) {
                recreate();
                return;
            }
            if (ticks % 120 == 0) updateCalendar();
            if (ticks % 12 == 0) {
                updateHome(false); // co minutę
                updateSun();
            }
            if (ticks % 60 == 7) cloudBackup(false, null); // co 5 minut: zapis do HA, jeśli coś się zmieniło
            if (ticks++ % 120 == 0) updateWeather(); // co 10 minut
            checkSaver();
            if (ticks % 60 == 3) autoUpdateCheck(); // co 5 minut sprawdza, czy minęło 12 h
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
        HaPanel.demo = getIntent().getBooleanExtra("demo", false);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        nightApplied = isNight();
        theme = Themes.get(nightApplied ? NIGHT_THEME : prefs.getInt("theme", 0));
        if (theme.bg == null) { // tapeta systemowa pod launcherem
            getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER);
        }
        android.widget.FrameLayout frame = new android.widget.FrameLayout(this);
        frame.addView(buildUi());
        // komunikaty na wierzchu: brama przy powrocie, powiadomienia z Home Assistant
        banners = new LinearLayout(this);
        banners.setOrientation(LinearLayout.VERTICAL);
        android.widget.FrameLayout.LayoutParams bl = new android.widget.FrameLayout.LayoutParams(
                dp(640), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        bl.topMargin = dp(16);
        frame.addView(banners, bl);
        setContentView(frame);
        NotifService.listener = this;
        ui.postDelayed(this::startupActions, 3000);
        if (HaPanel.demo && getIntent().getBooleanExtra("arrive", false)) ui.postDelayed(() -> showArrival("cover.brama"), 800);
        if (HaPanel.demo && getIntent().getBooleanExtra("notify", false))
            ui.postDelayed(() -> showBanner(R.drawable.ic_bell, getString(R.string.demo_notif_title), "Home Assistant", 0), 800);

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
        lastTouch = System.currentTimeMillis();
        if (installPending) { // wraca z ekranu zgody na instalację
            if (getPackageManager().canRequestPackageInstalls()) installUpdate();
            else offerUpdate(updateVersion, updateUrl); // bez zgody — baner zostaje
            installPending = false;
        }
        ui.removeCallbacks(statsTick);
        ui.post(statsTick);
        applyBrightness();
    }

    @Override
    protected void onPause() {
        ui.removeCallbacks(statsTick);
        super.onPause();
    }

    /**
     * Czy launcher był widoczny w chwili wciśnięcia Home. (Nie „resumed” — Android przed
     * onNewIntent robi krótką pauzę, ale nie zatrzymuje widocznej aktywności.)
     */
    private boolean visible;

    /**
     * Przycisk Home, gdy launcher już działa. Na wierzchu: powrót do listy aplikacji (zamyka panel
     * i edycję, przewija na początek). Z innej aplikacji: zostaje panel (np. jazda),
     * tylko panel ostatnich aplikacji się zamyka.
     */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (grid == null || !Intent.ACTION_MAIN.equals(intent.getAction())
                || !intent.hasCategory(Intent.CATEGORY_HOME)) return;
        if (visible) {
            if (panel != 0 || editMode) setPanel(0);
            else if (showHidden) {
                showHidden = false;
                refresh();
            }
            grid.smoothScrollToPosition(0);
        } else if (panel == 3) {
            setPanel(0);
        }
    }

    @Override
    protected void onDestroy() {
        if (NotifService.listener == this) NotifService.listener = null;
        if (assist != null) assist.destroy();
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
        root.setBackground(theme.bg == null ? new ColorDrawable(0x73000000) // przyciemniona tapeta
                : new GradientDrawable(GradientDrawable.Orientation.TL_BR, theme.bg));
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
        time.setOnClickListener(v -> new QuickControls(this).show()); // głośność i jasność
        time.setOnLongClickListener(v -> {
            profilesDialog(); // szybka zmiana profilu
            return true;
        });
        left.addView(time);

        TextClock date = new TextClock(this);
        String dp = android.text.format.DateFormat.getBestDateTimePattern(
                getResources().getConfiguration().getLocales().get(0), "EEEEdMMMM");
        date.setFormat24Hour(dp);
        date.setFormat12Hour(dp);
        date.setTextColor(0xB3FFFFFF);
        date.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        left.addView(date);

        weatherText = new TextView(this); // pogoda z Home Assistant
        weatherText.setTextColor(0xE6FFFFFF);
        weatherText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        weatherText.setSingleLine(true);
        weatherText.setEllipsize(TextUtils.TruncateAt.END);
        weatherText.setVisibility(View.GONE);
        weatherText.setOnClickListener(v -> forecastDialog());
        LinearLayout.LayoutParams wl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wl.topMargin = dp(4);
        left.addView(weatherText, wl);
        infoRow = new LinearLayout(this);
        infoRow.setGravity(Gravity.CENTER_VERTICAL);
        infoRow.setVisibility(View.GONE);
        homeText = new TextView(this);
        homeText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        homeText.setSingleLine(true);
        homeText.setVisibility(View.GONE);
        homeText.setPadding(0, 0, dp(12), 0);
        homeText.setOnClickListener(v -> homeDialog());
        infoRow.addView(homeText);
        calText = new TextView(this);
        calText.setTextColor(0xCCFFFFFF);
        calText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        calText.setSingleLine(true);
        calText.setEllipsize(TextUtils.TruncateAt.END);
        calText.setVisibility(View.GONE);
        calText.setOnClickListener(v -> calendarDialog());
        infoRow.addView(calText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        il.topMargin = dp(2);
        left.addView(infoRow, il);

        Drawable playIcon = null;
        try {
            playIcon = getPackageManager().getApplicationIcon(PLAY_STORE);
        } catch (PackageManager.NameNotFoundException ignored) {
        }
        View[] quick = {
                quickTile(playIcon, false, getString(R.string.play_store), v -> openPackage(PLAY_STORE)),
                quickTile(getDrawable(R.drawable.ic_wifi), true, "Wi-Fi", v -> openSettings(Settings.ACTION_WIFI_SETTINGS)),
                quickTile(getDrawable(R.drawable.ic_bluetooth), true, "Bluetooth", v -> openSettings(Settings.ACTION_BLUETOOTH_SETTINGS)),
                quickTile(getDrawable(R.drawable.ic_settings), true, getString(R.string.settings), v -> openSettings(Settings.ACTION_SETTINGS)),
        };
        // na wysokich ekranach (tablety) skróty mają stałą wysokość zamiast rozciągać się w pionie
        tall = getResources().getConfiguration().screenHeightDp > 520;
        LinearLayout row = null;
        for (int i = 0; i < quick.length; i++) {
            if (i % 2 == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                // rzędy skrótów rosną i wypełniają miejsce między zegarem a statystykami
                LinearLayout.LayoutParams rlp = tall
                        ? new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(110))
                        : new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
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
        if (tall) left.addView(new View(this), new LinearLayout.LayoutParams(0, 0, 1f));
        // pasek „Teraz gra” (gdy coś gra); na niskim ekranie auta zastępuje statystyki
        media = new MediaCard(this);
        media.onVisibility = () -> {
            if (!tall) statsView.setVisibility(media.view.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
        };
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.topMargin = dp(10);
        left.addView(media.view, mlp);
        // mini statystyki pod skrótami, na całą szerokość
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(10);
        statsView = statsTile();
        statsView.setOnClickListener(v -> new QuickControls(this).show());
        statsView.setOnLongClickListener(v -> { // szczegóły zużycia danych w tym miesiącu
            long away = prefs.getLong("data_away", 0), home = prefs.getLong("data_home", 0);
            Toast.makeText(this, prefs.getString("arrive_ssid", "").isEmpty() ? getString(R.string.data_total, bytes(away + home))
                    : getString(R.string.data_away, bytes(away), bytes(home)), Toast.LENGTH_LONG).show();
            return true;
        });
        left.addView(statsView, slp);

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

        hiddenToggle = iconBtn(R.drawable.ic_eye, getString(R.string.show_hidden), v -> {
            showHidden = !showHidden;
            refresh();
        });
        bar.addView(hiddenToggle, iconLp());
        // głos do Home Assistant (Assist)
        micBtn = iconBtn(R.drawable.ic_mic, getString(R.string.assist), v -> assist.start());
        micBtn.setBackground(roundBg(0xFF18BCF2, 18));
        bar.addView(micBtn, iconLp());

        // ustawienia połączenia z Home Assistant (tylko w panelu widżetów)
        haBtn = iconBtn(R.drawable.ic_home_auto, getString(R.string.ha_connection), v -> widgets.ha.openSettings());
        haBtn.setVisibility(View.GONE);
        bar.addView(haBtn, iconLp());

        // ustawienia: motyw, tryb nocny, pogoda, brama, muzyka, kopia (tylko w trybie edycji)
        paletteBtn = iconBtn(R.drawable.ic_settings, getString(R.string.settings), v -> showSettings());
        paletteBtn.setVisibility(View.GONE);
        bar.addView(paletteBtn, iconLp());

        editToggle = iconBtn(R.drawable.ic_edit, getString(R.string.edit), v -> {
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
        widgetBtn.setContentDescription(getString(R.string.widgets));
        widgetBtn.setOnClickListener(v -> setPanel(panel == 1 ? 0 : 1));
        LinearLayout.LayoutParams wbLp = new LinearLayout.LayoutParams(dp(36), dp(36));
        wbLp.leftMargin = dp(10);
        bar.addView(widgetBtn, wbLp);
        driveBtn = iconBtn(R.drawable.ic_car, getString(R.string.drive), v -> setPanel(panel == 2 ? 0 : 2));
        bar.addView(driveBtn, iconLp());
        // ostatnie aplikacje: systemowy przycisk „ostatnie” należy do wyłączonego Launcher3
        recentsBtn = iconBtn(R.drawable.ic_recents, getString(R.string.recents), v -> setPanel(panel == 3 ? 0 : 3));
        bar.addView(recentsBtn, iconLp());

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
            if (!editMode) launchItem(shown.get(pos));
        });
        grid.setOnItemLongClickListener((p, v, pos, id) -> {
            if (editMode) { // przeciągnij, aby zmienić kolejność
                dragPos = pos;
                v.startDragAndDrop(android.content.ClipData.newPlainText("app", ""),
                        new View.DragShadowBuilder(v), null, 0);
                adapter.notifyDataSetChanged();
                return true;
            }
            showMenu(v, shown.get(pos));
            return true;
        });
        grid.setOnDragListener((v, e) -> {
            switch (e.getAction()) {
                case android.view.DragEvent.ACTION_DRAG_STARTED:
                    return dragPos >= 0;
                case android.view.DragEvent.ACTION_DRAG_LOCATION: {
                    int y = (int) e.getY();
                    if (y > grid.getHeight() - dp(70)) grid.smoothScrollBy(dp(24), 60);
                    else if (y < dp(70)) grid.smoothScrollBy(-dp(24), 60);
                    int t = grid.pointToPosition((int) e.getX(), y);
                    if (t != GridView.INVALID_POSITION && t != dragPos && moveTo(dragPos, t)) dragPos = t;
                    return true;
                }
                case android.view.DragEvent.ACTION_DRAG_ENDED:
                    dragPos = -1;
                    refresh();
                    return true;
                default:
                    return true;
            }
        });
        right.addView(grid, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        widgets = new WidgetPanel(this, prefs);
        widgets.ha.onConfigChanged = this::refresh;
        widgets.view.setVisibility(View.GONE);
        right.addView(widgets.view, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        drive = new DrivePanel(this, prefs, widgets.ha, this);
        assist = new Assist(this, widgets.ha, this);
        drive.view.setVisibility(View.GONE);
        right.addView(drive.view, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        recents = new RecentsPanel(this, this, theme.accent);
        recents.onChanged = () -> {
            if (panel == 3) header.setText(RecentsPanel.hasAccess(this)
                    ? getString(R.string.recents_count, recents.count()) : getString(R.string.recents));
        };
        recents.view.setVisibility(View.GONE);
        right.addView(recents.view, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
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
        String sys = (t >= 0 ? "CPU " + t + "°C   " : "") + getString(R.string.uptime, uptime());
        sysText.setText(sys);
        sysText.setTextColor(t >= 80 ? 0xFFFF7043 : t >= 70 ? 0xFFFFD54F : 0xD9FFFFFF);
        try {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            android.net.wifi.WifiInfo wi = wm.isWifiEnabled() ? wm.getConnectionInfo() : null;
            if (wi == null || wi.getNetworkId() == -1) {
                wifiText.setText(getString(R.string.wifi_off) + trackData(null));
                checkArrival(null);
            } else {
                String ssid = wi.getSSID();
                // nazwa nieczytelna (np. bez lokalizacji) — brak wiedzy, stan bramy się nie zmienia
                if (ssid != null && !ssid.contains("unknown")) checkArrival(ssid.replace("\"", ""));
                String data = trackData(ssid != null && !ssid.contains("unknown") ? ssid.replace("\"", "") : null);
                if (ssid == null || ssid.contains("unknown")) ssid = getString(R.string.wifi_connected);
                ssid = HaPanel.demo ? getString(R.string.wifi_demo) : ssid.replace("\"", "");
                int lvl = WifiManager.calculateSignalLevel(wi.getRssi(), 5); // 0..4
                String bars = "▂▄▆█".substring(0, Math.max(1, lvl));
                // zamiast siły sygnału w dBm: dane zużyte w tym miesiącu poza domem
                wifiText.setText(data.isEmpty() ? getString(R.string.wifi_fmt, ssid, bars, wi.getRssi())
                        : "Wi-Fi " + ssid + " " + bars + data);
            }
        } catch (Exception e) {
            wifiText.setText(getString(R.string.wifi_unknown));
        }
        try {
            ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            long used = mi.totalMem - mi.availMem;
            ramText.setText(getString(R.string.ram_free, gb(mi.availMem), gb(mi.totalMem)));
            healthCheck(t, mi.availMem);
            ramBar.setProgress((int) (used * 1000 / Math.max(1, mi.totalMem)));
        } catch (Exception ignored) {
        }
        try {
            StatFs fs = new StatFs(Environment.getDataDirectory().getPath());
            long total = fs.getTotalBytes(), free = fs.getAvailableBytes();
            diskText.setText(getString(R.string.disk_free, gb(free), gb(total)));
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
    /** Przycisk edycji kafelka: jednakowy okrągły przycisk z ikonką wektorową. */
    private ImageView ctrl(LinearLayout row, int icon, String desc, View.OnClickListener click) {
        ImageView b = new ImageView(this);
        b.setImageResource(icon);
        b.setImageTintList(ColorStateList.valueOf(Color.WHITE));
        b.setScaleType(ImageView.ScaleType.FIT_CENTER);
        b.setPadding(dp(6), dp(6), dp(6), dp(6));
        b.setBackground(roundBg(0x2EFFFFFF, 15));
        b.setContentDescription(desc);
        b.setOnClickListener(click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(34), dp(34));
        lp.leftMargin = lp.rightMargin = dp(6);
        row.addView(b, lp);
        return b;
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
        // stara wersja zapisywała tu też kolejność widżetów ("ha:…|w:…") — wtedy to nie jest kolejność aplikacji
        if (raw.contains("|ha:") || raw.startsWith("ha:") || raw.contains("|w:") || raw.startsWith("w:")) raw = "";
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

    /** Mały ekran wyglądu: podgląd motywów, wybór od razu przebudowuje ekran. */
    private void showThemes() {
        int cur = prefs.getInt("theme", 0);
        android.widget.GridLayout grid = new android.widget.GridLayout(this);
        grid.setColumnCount(4);
        grid.setPadding(dp(16), dp(12), dp(16), dp(4));
        android.app.AlertDialog[] dlg = new android.app.AlertDialog[1];
        for (int i = 0; i < Themes.ALL.length; i++) {
            Themes.Theme t = Themes.ALL[i];
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            cell.setPadding(dp(8), dp(8), dp(8), dp(8));

            android.widget.FrameLayout sw = new android.widget.FrameLayout(this);
            GradientDrawable g = t.bg == null
                    ? new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xFF5B6B7F, 0xFF2E3A48, 0xFF6F5B7F})
                    : new GradientDrawable(GradientDrawable.Orientation.TL_BR, t.bg);
            g.setCornerRadius(dp(14));
            if (i == cur) g.setStroke(dp(3), Color.WHITE);
            else g.setStroke(dp(1), 0x40FFFFFF);
            sw.setBackground(g);
            View dot = new View(this);
            GradientDrawable dg = new GradientDrawable();
            dg.setColor(t.accent);
            dg.setCornerRadius(dp(9));
            dot.setBackground(dg);
            android.widget.FrameLayout.LayoutParams dl = new android.widget.FrameLayout.LayoutParams(dp(36), dp(18),
                    Gravity.BOTTOM | Gravity.END);
            dl.setMargins(0, 0, dp(10), dp(10));
            sw.addView(dot, dl);
            cell.addView(sw, new LinearLayout.LayoutParams(dp(130), dp(80)));

            TextView name = new TextView(this);
            name.setText(i == cur ? "✓ " + getString(t.name) : getString(t.name));
            name.setTextColor(Color.WHITE);
            name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            name.setPadding(0, dp(6), 0, 0);
            cell.addView(name);

            final int idx = i;
            cell.setOnClickListener(v -> {
                prefs.edit().putInt("theme", idx).apply();
                if (dlg[0] != null) dlg[0].dismiss();
                recreate();
            });
            grid.addView(cell);
        }
        dlg[0] = new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(R.string.appearance)
                .setView(grid)
                .setNegativeButton(R.string.close, null)
                .show();
    }

    private LinearLayout.LayoutParams iconLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(36), dp(36));
        lp.leftMargin = dp(10);
        return lp;
    }

    private void setPanel(int p) {
        panel = p;
        showWidgets = p == 1;
        editMode = false;
        widgets.setEditing(false);
        grid.setVisibility(p == 0 ? View.VISIBLE : View.GONE);
        widgets.view.setVisibility(p == 1 ? View.VISIBLE : View.GONE);
        drive.view.setVisibility(p == 2 ? View.VISIBLE : View.GONE);
        recents.view.setVisibility(p == 3 ? View.VISIBLE : View.GONE);
        editToggle.setVisibility(p == 3 ? View.GONE : View.VISIBLE);
        recentsBtn.setBackground(roundBg(p == 3 ? theme.accent : 0x26FFFFFF, 18));
        if (p == 1) widgets.rebuild(); // kafelki HA odświeżają się w panelu, który jest widoczny
        hiddenToggle.setVisibility(p == 0 ? View.VISIBLE : View.GONE);
        widgetBtn.setBackground(roundBg(p == 1 ? theme.accent : 0x26FFFFFF, 18));
        driveBtn.setBackground(roundBg(p == 2 ? theme.accent : 0x26FFFFFF, 18));
        refresh();
    }

    @Override
    protected void onStart() {
        super.onStart();
        visible = true;
        if (widgets != null) widgets.start();
        if (media != null) media.start();
    }

    @Override
    protected void onStop() {
        visible = false;
        if (widgets != null) widgets.stop();
        if (media != null) media.stop();
        super.onStop();
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if ((req == REQ_EXPORT || req == REQ_IMPORT) && res == RESULT_OK && data != null && data.getData() != null) {
            backupResult(req, data.getData());
            return;
        }
        if (widgets != null && widgets.onResult(req, res, data)) return;
        super.onActivityResult(req, res, data);
    }

    private void refresh() {
        paletteBtn.setVisibility(editMode ? View.VISIBLE : View.GONE);
        List<String> favs = favList();
        Set<String> hid = hidden();
        final List<String> order = orderList();
        boolean showHid = showHidden || editMode;
        List<AppItem> pool = withFolders();
        shown.clear();
        for (String f : favs) {
            for (AppItem a : pool) {
                if (a.key().equals(f) && (showHid || !hid.contains(f))) shown.add(a);
            }
        }
        int hiddenCount = 0;
        List<AppItem> rest = new ArrayList<>();
        for (AppItem a : pool) {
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
        micBtn.setVisibility(widgets.ha.configured() && !editMode ? View.VISIBLE : View.GONE);
        if (panel == 3) {
            recents.rebuild(); // ustawia nagłówek z liczbą
            return;
        }
        if (panel == 2) {
            drive.rebuild(editMode);
            editToggle.setImageDrawable(getDrawable(editMode ? R.drawable.ic_check : R.drawable.ic_edit));
            editToggle.setBackground(roundBg(editMode ? theme.accent : 0x26FFFFFF, 18));
            header.setText(getString(editMode ? R.string.drive_edit : R.string.drive));
            return;
        }
        if (showWidgets) {
            boolean ok = widgets.ha.configured();
            haBtn.setBackground(roundBg(ok ? 0xFF18BCF2 : 0xFFB26A00, 18)); // niebieski jak HA; pomarańczowy = brak ustawień
            haBtn.setContentDescription(getString(ok ? R.string.ha_connection : R.string.ha_connection_set));
            widgets.setEditing(editMode);
            editToggle.setImageDrawable(getDrawable(editMode ? R.drawable.ic_check : R.drawable.ic_edit));
            editToggle.setBackground(roundBg(editMode ? theme.accent : 0x26FFFFFF, 18));
            header.setText(getString(editMode ? R.string.widgets_edit : R.string.widgets));
            header.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
            return;
        }
        header.setText(editMode
                ? getString(R.string.apps_edit)
                : getString(R.string.apps_count, all.size() - hiddenCount));
        header.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        hiddenToggle.setVisibility(!editMode && (hiddenCount > 0 || showHidden) ? View.VISIBLE : View.GONE);
        hiddenToggle.setImageDrawable(getDrawable(showHidden ? R.drawable.ic_eye_off : R.drawable.ic_eye));
        hiddenToggle.setContentDescription(showHidden ? getString(R.string.hide_hidden) : getString(R.string.show_hidden_n, hiddenCount));
        hiddenToggle.setBackground(roundBg(showHidden ? theme.accent : 0x26FFFFFF, 18));
        editToggle.setImageDrawable(getDrawable(editMode ? R.drawable.ic_check : R.drawable.ic_edit));
        editToggle.setContentDescription(getString(editMode ? R.string.done : R.string.edit));
        editToggle.setBackground(roundBg(editMode ? theme.accent : 0x26FFFFFF, 18));
        adapter.notifyDataSetChanged();
    }

    private static int orderIndex(List<String> order, AppItem a) {
        int i = order.indexOf(a.key());
        return i < 0 ? Integer.MAX_VALUE : i;
    }

    /** Zamienia kafelek z sąsiadem (dir = -1 / +1) w obrębie tej samej sekcji. */
    private int dragPos = -1;

    /** Przenosi aplikację na miejsce innej (ulubione zostają przed resztą). */
    private boolean moveTo(int from, int to) {
        if (from < 0 || to < 0 || from >= shown.size() || to >= shown.size()) return false;
        List<String> favs = favList();
        String a = shown.get(from).key();
        String b = shown.get(to).key();
        boolean fa = favs.contains(a);
        if (fa != favs.contains(b)) return false;
        List<String> group;
        if (fa) group = favs;
        else {
            group = new ArrayList<>();
            for (AppItem x : shown) if (!favs.contains(x.key())) group.add(x.key());
        }
        int bi = group.indexOf(b);
        group.remove(a);
        group.add(bi, a);
        if (fa) saveFavs(group);
        else prefs.edit().putString(KEY_ORDER, TextUtils.join("\n", group)).apply();
        refresh();
        return true;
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

    private void launchItem(AppItem a) {
        if (a.folder != null) openFolder(a);
        else launch(a);
    }

    @Override
    public void launch(AppItem a) {
        if (a.folder != null) {
            openFolder(a);
            return;
        }
        Intent i = new Intent(Intent.ACTION_MAIN)
                .setComponent(a.cn)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        try {
            startActivity(i);
        } catch (Exception e) {
            Toast.makeText(this, getString(R.string.cannot_launch, a.label), Toast.LENGTH_SHORT).show();
        }
    }

    private void openPackage(String pkg) {
        Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
        if (i == null) {
            Toast.makeText(this, getString(R.string.no_app, pkg), Toast.LENGTH_SHORT).show();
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
                Toast.makeText(this, R.string.settings_unavailable, Toast.LENGTH_SHORT).show();
            }
        }
    }

    /** Menu aplikacji po przytrzymaniu: karta z nagłówkiem (ikona, nazwa) i opcjami z ikonkami. */
    private void showMenu(View anchor, AppItem a) {
        final String k = a.key();
        final boolean fav = favList().contains(k);
        final boolean hid = hidden().contains(k);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(8), dp(8), dp(8), dp(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF232733);
        bg.setCornerRadius(dp(20));
        bg.setStroke(dp(1), 0x26FFFFFF);
        box.setBackground(bg);
        box.setElevation(dp(16));

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(12), dp(8), dp(12), dp(12));
        ImageView ic = new ImageView(this);
        ic.setImageDrawable(a.icon);
        head.addView(ic, new LinearLayout.LayoutParams(dp(40), dp(40)));
        TextView name = new TextView(this);
        name.setText(a.label);
        name.setTextColor(Color.WHITE);
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setPadding(dp(14), 0, 0, 0);
        head.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        box.addView(head);
        View line = new View(this);
        line.setBackgroundColor(0x1FFFFFFF);
        LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        ll.bottomMargin = dp(6);
        box.addView(line, ll);

        android.widget.PopupWindow pw = new android.widget.PopupWindow(box, dp(320),
                ViewGroup.LayoutParams.WRAP_CONTENT, true);
        pw.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        pw.setOutsideTouchable(true);
        pw.setElevation(dp(16));

        menuRow(box, pw, fav ? R.drawable.ic_star : R.drawable.ic_star_outline, fav ? 0xFFFFD54F : Color.WHITE,
                getString(fav ? R.string.fav_remove : R.string.fav_add), () -> toggleFav(k));
        if (a.folder != null) {
            menuRow(box, pw, R.drawable.ic_edit, Color.WHITE, getString(R.string.folder_rename), () -> renameFolder(a.folder));
            menuRow(box, pw, R.drawable.ic_delete, 0xFFFF8A80, getString(R.string.folder_delete), () -> deleteFolder(a.folder));
            box.measure(View.MeasureSpec.makeMeasureSpec(dp(320), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            int[] fl = new int[2];
            anchor.getLocationOnScreen(fl);
            pw.showAtLocation(anchor, Gravity.TOP | Gravity.START,
                    Math.max(dp(8), Math.min(fl[0], getResources().getDisplayMetrics().widthPixels - dp(328))),
                    Math.max(dp(8), fl[1]));
            return;
        }
        menuRow(box, pw, R.drawable.ic_folder, Color.WHITE, getString(R.string.folder_add), () -> addToFolder(k));
        menuRow(box, pw, hid ? R.drawable.ic_eye : R.drawable.ic_eye_off, Color.WHITE,
                getString(hid ? R.string.unhide : R.string.hide), () -> toggleHidden(k));
        menuRow(box, pw, R.drawable.ic_edit, Color.WHITE, getString(R.string.edit_layout), () -> {
            editMode = true;
            refresh();
        });
        menuRow(box, pw, R.drawable.ic_info, Color.WHITE, getString(R.string.app_info), () ->
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", a.cn.getPackageName(), null))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)));
        menuRow(box, pw, R.drawable.ic_delete, 0xFFFF8A80, getString(R.string.uninstall), () ->
                startActivity(new Intent(Intent.ACTION_DELETE,
                        Uri.fromParts("package", a.cn.getPackageName(), null))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)));

        // obok kafelka, w granicach ekranu
        box.measure(View.MeasureSpec.makeMeasureSpec(dp(320), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int[] loc = new int[2];
        anchor.getLocationOnScreen(loc);
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        int x = loc[0] + anchor.getWidth() / 2 - dp(160);
        int y = loc[1] + anchor.getHeight() / 2 - box.getMeasuredHeight() / 2;
        x = Math.max(dp(8), Math.min(x, dm.widthPixels - dp(328)));
        y = Math.max(dp(8), Math.min(y, dm.heightPixels - box.getMeasuredHeight() - dp(8)));
        pw.showAtLocation(anchor, Gravity.TOP | Gravity.START, x, y);
    }

    private void menuRow(LinearLayout box, android.widget.PopupWindow pw, int icon, int tint, String text, Runnable action) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(14), 0, dp(14), 0);
        r.setBackground(roundBg(0x00FFFFFF, 14));
        ImageView i = new ImageView(this);
        i.setImageResource(icon);
        i.setImageTintList(ColorStateList.valueOf(tint));
        r.addView(i, new LinearLayout.LayoutParams(dp(24), dp(24)));
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(tint == Color.WHITE || tint == 0xFFFFD54F ? Color.WHITE : tint);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        t.setPadding(dp(16), 0, 0, 0);
        r.addView(t);
        r.setOnClickListener(v -> {
            pw.dismiss();
            action.run();
        });
        box.addView(r, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)));
    }

    // ---------------------------------------------------------------- tryb jazdy (DrivePanel.Host)

    @Override
    public AppItem app(String key) {
        for (AppItem a : all) if (a.key().equals(key)) return a;
        return null;
    }

    @Override
    public List<AppItem> apps() {
        return all;
    }

    // ---------------------------------------------------------------- foldery

    /** Foldery: JSON [{"id":"f1","n":"Wideo","a":["pakiet/klasa",…]}]. */
    private org.json.JSONArray folders() {
        try {
            return new org.json.JSONArray(prefs.getString("folders", "[]"));
        } catch (Exception e) {
            return new org.json.JSONArray();
        }
    }

    private void saveFolders(org.json.JSONArray a) {
        // puste foldery znikają
        org.json.JSONArray out = new org.json.JSONArray();
        for (int i = 0; i < a.length(); i++) {
            org.json.JSONObject f = a.optJSONObject(i);
            if (f != null && f.optJSONArray("a") != null && f.optJSONArray("a").length() > 0) out.put(f);
        }
        prefs.edit().putString("folders", out.toString()).apply();
    }

    /** Aplikacje spoza folderów + foldery (z ikoną złożoną z ikon aplikacji). */
    private List<AppItem> withFolders() {
        org.json.JSONArray fs = folders();
        if (fs.length() == 0) return all;
        Set<String> inFolder = new HashSet<>();
        List<AppItem> out = new ArrayList<>();
        for (int i = 0; i < fs.length(); i++) {
            org.json.JSONObject f = fs.optJSONObject(i);
            if (f == null) continue;
            AppItem fi = new AppItem();
            fi.folder = f.optString("id");
            fi.label = f.optString("n");
            fi.members = new ArrayList<>();
            org.json.JSONArray m = f.optJSONArray("a");
            for (int j = 0; m != null && j < m.length(); j++) {
                AppItem a = app(m.optString(j));
                if (a != null) {
                    fi.members.add(a);
                    inFolder.add(a.key());
                }
            }
            if (fi.members.isEmpty()) continue;
            fi.icon = folderIcon(fi.members);
            out.add(fi);
        }
        for (AppItem a : all) if (!inFolder.contains(a.key())) out.add(a);
        out.sort((x, y) -> x.label.compareToIgnoreCase(y.label));
        return out;
    }

    private Drawable folderIcon(List<AppItem> members) {
        int size = 192, cell = 80, gap = 12;
        android.graphics.Bitmap b = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888);
        android.graphics.Canvas c = new android.graphics.Canvas(b);
        android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        p.setColor(0x40FFFFFF);
        c.drawRoundRect(0, 0, size, size, 44, 44, p);
        for (int i = 0; i < Math.min(4, members.size()); i++) {
            int x = gap + (i % 2) * (cell + gap), y = gap + (i / 2) * (cell + gap);
            if (members.size() <= 2) y += (cell + gap) / 2; // jeden rząd — na środku
            Drawable d = members.get(i).icon.getConstantState() != null
                    ? members.get(i).icon.getConstantState().newDrawable().mutate() : members.get(i).icon;
            d.setBounds(x, y, x + cell, y + cell);
            d.draw(c);
        }
        return new android.graphics.drawable.BitmapDrawable(getResources(), b);
    }

    private void addToFolder(String appKey) {
        org.json.JSONArray fs = folders();
        List<String> names = new ArrayList<>();
        for (int i = 0; i < fs.length(); i++) names.add(fs.optJSONObject(i).optString("n"));
        names.add(getString(R.string.folder_new));
        dialog().setTitle(R.string.folder_add)
                .setItems(names.toArray(new String[0]), (d, w) -> {
                    if (w < fs.length()) {
                        putInFolder(fs, w, appKey);
                        return;
                    }
                    askName(getString(R.string.folder_new), "", name -> {
                        try {
                            fs.put(new org.json.JSONObject().put("id", "f" + System.currentTimeMillis())
                                    .put("n", name).put("a", new org.json.JSONArray()));
                        } catch (Exception ignored) {
                        }
                        putInFolder(fs, fs.length() - 1, appKey);
                    });
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void putInFolder(org.json.JSONArray fs, int idx, String appKey) {
        // aplikacja może być tylko w jednym folderze
        for (int i = 0; i < fs.length(); i++) removeKey(fs.optJSONObject(i).optJSONArray("a"), appKey);
        fs.optJSONObject(idx).optJSONArray("a").put(appKey);
        saveFolders(fs);
        refresh();
    }

    private static void removeKey(org.json.JSONArray a, String key) {
        if (a == null) return;
        for (int i = a.length() - 1; i >= 0; i--) if (key.equals(a.optString(i))) a.remove(i);
    }

    private void renameFolder(String id) {
        org.json.JSONArray fs = folders();
        for (int i = 0; i < fs.length(); i++) {
            org.json.JSONObject f = fs.optJSONObject(i);
            if (!id.equals(f.optString("id"))) continue;
            askName(getString(R.string.folder_rename), f.optString("n"), name -> {
                try {
                    f.put("n", name);
                } catch (Exception ignored) {
                }
                saveFolders(fs);
                refresh();
            });
        }
    }

    private void deleteFolder(String id) {
        org.json.JSONArray fs = folders();
        for (int i = fs.length() - 1; i >= 0; i--) if (id.equals(fs.optJSONObject(i).optString("id"))) fs.remove(i);
        saveFolders(fs);
        refresh();
    }

    private void askName(String title, String current, java.util.function.Consumer<String> done) {
        android.widget.EditText e = new android.widget.EditText(this);
        e.setSingleLine(true);
        e.setHint(R.string.folder_name);
        e.setText(current);
        LinearLayout box = new LinearLayout(this);
        box.setPadding(dp(24), dp(8), dp(24), 0);
        box.addView(e, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        dialog().setTitle(title).setView(box)
                .setPositiveButton(R.string.save, (d, w) -> {
                    String n = e.getText().toString().trim();
                    if (!n.isEmpty()) done.accept(n);
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    /** Okno folderu: siatka aplikacji; dotknięcie uruchamia, przytrzymanie wyjmuje z folderu. */
    private void openFolder(AppItem f) {
        GridView g = new GridView(this);
        g.setNumColumns(Math.min(5, Math.max(3, f.members.size())));
        g.setVerticalSpacing(dp(10));
        g.setHorizontalSpacing(dp(10));
        g.setPadding(dp(16), dp(8), dp(16), dp(8));
        g.setSelector(new ColorDrawable(Color.TRANSPARENT));
        android.app.AlertDialog[] dlg = new android.app.AlertDialog[1];
        g.setAdapter(new BaseAdapter() {
            public int getCount() { return f.members.size(); }
            public Object getItem(int p) { return f.members.get(p); }
            public long getItemId(int p) { return p; }
            public View getView(int p, View cv, ViewGroup parent) {
                AppItem a = f.members.get(p);
                LinearLayout t = new LinearLayout(MainActivity.this);
                t.setOrientation(LinearLayout.VERTICAL);
                t.setGravity(Gravity.CENTER);
                t.setPadding(dp(6), dp(12), dp(6), dp(10));
                t.setBackground(roundBg(0x1FFFFFFF, 18));
                ImageView iv = new ImageView(MainActivity.this);
                iv.setImageDrawable(a.icon);
                t.addView(iv, new LinearLayout.LayoutParams(dp(64), dp(64)));
                TextView l = new TextView(MainActivity.this);
                l.setText(a.label);
                l.setTextColor(Color.WHITE);
                l.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
                l.setSingleLine(true);
                l.setEllipsize(TextUtils.TruncateAt.END);
                l.setGravity(Gravity.CENTER);
                l.setPadding(0, dp(6), 0, 0);
                t.addView(l, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                return t;
            }
        });
        g.setOnItemClickListener((p, v, pos, id) -> {
            dlg[0].dismiss();
            launch(f.members.get(pos));
        });
        g.setOnItemLongClickListener((p, v, pos, id) -> {
            org.json.JSONArray fs = folders();
            for (int i = 0; i < fs.length(); i++) removeKey(fs.optJSONObject(i).optJSONArray("a"), f.members.get(pos).key());
            saveFolders(fs);
            dlg[0].dismiss();
            Toast.makeText(this, R.string.folder_removed, Toast.LENGTH_SHORT).show();
            refresh();
            return true;
        });
        TextView hint = new TextView(this);
        hint.setText(R.string.folder_hint);
        hint.setTextColor(0x99FFFFFF);
        hint.setPadding(dp(24), 0, dp(24), dp(8));
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(g, new LinearLayout.LayoutParams(dp(f.members.size() > 3 ? 700 : 480), ViewGroup.LayoutParams.WRAP_CONTENT));
        box.addView(hint);
        dlg[0] = dialog().setTitle(f.label).setView(box).setNegativeButton(R.string.close, null).show();
    }

    // ---------------------------------------------------------------- ustawienia

    private android.app.AlertDialog.Builder dialog() {
        return new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert);
    }

    /** Ekran ustawień: każda pozycja z bieżącą wartością, dotknięcie otwiera szczegóły. */
    private void showSettings() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(8), dp(4), dp(8), dp(4));
        android.app.AlertDialog[] dlg = new android.app.AlertDialog[1];
        Runnable[] actions = {
                this::profilesDialog, this::showThemes, this::nightDialog, this::saverDialog, this::weatherDialog,
                this::calendarPickDialog, this::homeWatchDialog, this::arrivalDialog,
                this::autoDriveDialog, this::startupDialog, this::notifDialog, () -> widgets.ha.openSettings(),
                this::backupDialog, this::cloudDialog, this::updateDialog};
        String[][] rows = {
                {getString(R.string.profiles), profileLabel(prefs.getString("profile_current", ""))},
                {getString(R.string.appearance), getString(Themes.get(prefs.getInt("theme", 0)).name)},
                {getString(R.string.night_mode), nightSummary()},
                {getString(R.string.saver), saverSummary()},
                {getString(R.string.weather), weatherSummary()},
                {getString(R.string.calendar), calendarSummary()},
                {getString(R.string.home_status), watchList().isEmpty() ? getString(R.string.disabled) : getString(R.string.home_n, watchList().size())},
                {getString(R.string.arrival), arrivalSummary()},
                {getString(R.string.auto_drive), getString(prefs.getBoolean("auto_drive", false) ? R.string.access_on : R.string.disabled)},
                {getString(R.string.startup), startupSummary()},
                {getString(R.string.media_notif), getString(NotifService.enabled(this) ? R.string.access_on : R.string.access_off)},
                {getString(R.string.ha_connection), getString(widgets.ha.configured() ? R.string.access_on : R.string.ha_connection_set)},
                {getString(R.string.backup), getString(R.string.export) + " / " + getString(R.string.import_)},
                {getString(R.string.cloud_backup), cloudSummary()},
                {getString(R.string.updates), getString(R.string.version_fmt, Updater.currentVersion(this))},
        };
        for (int i = 0; i < rows.length; i++) {
            LinearLayout r = new LinearLayout(this);
            r.setOrientation(LinearLayout.VERTICAL);
            r.setPadding(dp(16), dp(8), dp(16), dp(8));
            r.setBackground(roundBg(0x00FFFFFF, 14));
            TextView t = new TextView(this);
            t.setText(rows[i][0]);
            t.setTextColor(Color.WHITE);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
            r.addView(t);
            TextView sub = new TextView(this);
            sub.setText(rows[i][1]);
            sub.setTextColor(0x99FFFFFF);
            sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            r.addView(sub);
            final Runnable go = actions[i];
            r.setOnClickListener(v -> {
                dlg[0].dismiss();
                go.run();
            });
            box.addView(r, new LinearLayout.LayoutParams(dp(520), ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(box);
        dlg[0] = dialog().setTitle(getString(R.string.settings) + " · " + Updater.currentVersion(this)).setView(sv).setNegativeButton(R.string.close, null).show();
    }

    // --- tryb nocny

    private static final int NIGHT_THEME = 6; // Czerń OLED

    private boolean isNight() {
        int mode = prefs.getInt("night_mode", 0);
        if (mode == 2) return true;
        if (mode == 3) return prefs.getBoolean("sun_down", false); // po zachodzie słońca (sun.sun z HA)
        if (mode != 1) return false;
        int from = prefs.getInt("night_from", 20), to = prefs.getInt("night_to", 6);
        int h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
        return from > to ? (h >= from || h < to) : (h >= from && h < to);
    }

    private void applyBrightness() {
        android.view.WindowManager.LayoutParams lp = getWindow().getAttributes();
        float want = nightApplied ? prefs.getInt("night_level", 12) / 100f
                : android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
        if (lp.screenBrightness != want) {
            lp.screenBrightness = want;
            getWindow().setAttributes(lp);
        }
    }

    private String nightSummary() {
        int mode = prefs.getInt("night_mode", 0);
        if (mode == 3) return getString(R.string.night_sun);
        return mode == 2 ? getString(R.string.night_always) : mode == 1
                ? getString(R.string.night_auto, prefs.getInt("night_from", 20), prefs.getInt("night_to", 6))
                : getString(R.string.disabled);
    }

    private void nightDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24), dp(8), dp(24), 0);
        TextView info = new TextView(this);
        info.setText(R.string.night_info);
        info.setTextColor(0xCCFFFFFF);
        box.addView(info);
        android.widget.RadioGroup rg = new android.widget.RadioGroup(this);
        String[] opts = {getString(R.string.disabled), getString(R.string.night_auto_short), getString(R.string.night_always), getString(R.string.night_sun)};
        for (int i = 0; i < opts.length; i++) {
            android.widget.RadioButton rb = new android.widget.RadioButton(this);
            rb.setText(opts[i]);
            rb.setId(100 + i);
            rg.addView(rb);
        }
        rg.check(100 + prefs.getInt("night_mode", 0));
        // tryb po lewej, godziny i jasność po prawej — mieści się na niskim ekranie auta
        LinearLayout cols = new LinearLayout(this);
        cols.addView(rg, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        cols.addView(right, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        box.addView(cols);
        LinearLayout hours = new LinearLayout(this);
        hours.setGravity(Gravity.CENTER_VERTICAL);
        android.widget.NumberPicker from = hourPicker(prefs.getInt("night_from", 20));
        android.widget.NumberPicker to = hourPicker(prefs.getInt("night_to", 6));
        hours.addView(caption(R.string.night_from));
        hours.addView(from);
        hours.addView(caption(R.string.night_to));
        hours.addView(to);
        right.addView(hours);
        android.widget.SeekBar level = new android.widget.SeekBar(this);
        level.setMax(60);
        level.setProgress(prefs.getInt("night_level", 12) - 5);
        right.addView(caption(R.string.night_level));
        right.addView(level);
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(box);
        dialog().setTitle(R.string.night_mode).setView(sv)
                .setPositiveButton(R.string.save, (d, w) -> {
                    prefs.edit().putInt("night_mode", rg.getCheckedRadioButtonId() - 100)
                            .putInt("night_from", from.getValue()).putInt("night_to", to.getValue())
                            .putInt("night_level", level.getProgress() + 5).apply();
                    recreate();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private android.widget.NumberPicker hourPicker(int v) {
        android.widget.NumberPicker p = new android.widget.NumberPicker(this);
        p.setMinValue(0);
        p.setMaxValue(23);
        p.setValue(v);
        String[] labels = new String[24];
        for (int i = 0; i < 24; i++) labels[i] = String.format(java.util.Locale.ROOT, "%02d:00", i);
        p.setDisplayedValues(labels); // formatter nie rysuje wartości przed pierwszym przewinięciem
        p.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        return p;
    }

    private TextView caption(int text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(0xCCFFFFFF);
        t.setPadding(dp(8), dp(8), dp(12), dp(4));
        return t;
    }

    // --- pogoda (encja weather.* z Home Assistant)

    private String weatherAuto;

    private String weatherSummary() {
        String w = prefs.getString("weather", "");
        if (!widgets.ha.configured()) return getString(R.string.weather_need_ha);
        return w.equals("off") ? getString(R.string.disabled) : w.isEmpty() ? getString(R.string.weather_auto) : w;
    }

    private void updateWeather() {
        String w = prefs.getString("weather", "");
        if (w.equals("off") || !widgets.ha.configured()) {
            weatherText.setVisibility(View.GONE);
            return;
        }
        if (w.isEmpty()) {
            if (weatherAuto == null) {
                widgets.ha.fetchEntities(new String[]{"weather"}, true, l -> {
                    weatherAuto = l.isEmpty() ? "" : l.get(0)[0];
                    if (!weatherAuto.isEmpty()) updateWeather();
                });
                return;
            }
            w = weatherAuto;
            if (w.isEmpty()) return;
        }
        widgets.ha.fetchState(w, st -> {
            String t = widgets.ha.weatherText(st);
            weatherText.setText(t);
            weatherText.setVisibility(t.isEmpty() ? View.GONE : View.VISIBLE);
        });
    }

    private void weatherDialog() {
        if (!widgets.ha.configured()) {
            Toast.makeText(this, R.string.weather_need_ha, Toast.LENGTH_LONG).show();
            return;
        }
        widgets.ha.fetchEntities(new String[]{"weather"}, false, l -> {
            List<String> labels = new ArrayList<>();
            labels.add(getString(R.string.weather_auto));
            labels.add(getString(R.string.disabled));
            for (String[] e : l) labels.add(e[1] + "  (" + e[0] + ")");
            dialog().setTitle(R.string.weather)
                    .setItems(labels.toArray(new String[0]), (d, w) -> {
                        prefs.edit().putString("weather", w == 0 ? "" : w == 1 ? "off" : l.get(w - 2)[0]).apply();
                        weatherAuto = null;
                        updateWeather();
                    })
                    .setNegativeButton(R.string.cancel, null)
                    .show();
        });
    }

    // --- brama przy powrocie

    private String arrivalSummary() {
        String e = prefs.getString("arrive_entity", ""), ssid = prefs.getString("arrive_ssid", "");
        return e.isEmpty() || ssid.isEmpty() ? getString(R.string.disabled) : widgets.ha.labelOf(e) + " · " + ssid;
    }

    private String currentSsid() {
        try {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            android.net.wifi.WifiInfo wi = wm.getConnectionInfo();
            String s = wi != null && wi.getNetworkId() != -1 ? wi.getSSID() : null;
            return s == null || s.contains("unknown") ? null : s.replace("\"", "");
        } catch (Exception e) {
            return null;
        }
    }

    private void arrivalDialog() {
        if (!widgets.ha.configured() && !HaPanel.demo) {
            Toast.makeText(this, R.string.weather_need_ha, Toast.LENGTH_LONG).show();
            return;
        }
        if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION}, 1);
        widgets.ha.fetchEntities(new String[]{"cover", "lock", "button", "script"}, false, l -> {
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(dp(24), dp(8), dp(24), 0);
            TextView info = new TextView(this);
            info.setText(R.string.arrival_info);
            info.setTextColor(0xCCFFFFFF);
            box.addView(info);
            box.addView(caption(R.string.arrival_entity));
            android.widget.Spinner sp = new android.widget.Spinner(this, android.widget.Spinner.MODE_DIALOG);
            List<String> labels = new ArrayList<>();
            labels.add(getString(R.string.disabled));
            String cur = prefs.getString("arrive_entity", "");
            int sel = 0;
            for (int i = 0; i < l.size(); i++) {
                labels.add(l.get(i)[1]);
                if (l.get(i)[0].equals(cur)) sel = i + 1;
            }
            sp.setAdapter(new android.widget.ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, labels));
            sp.setSelection(sel);
            box.addView(sp);
            box.addView(caption(R.string.arrival_ssid));
            android.widget.EditText ssid = new android.widget.EditText(this);
            ssid.setSingleLine(true);
            ssid.setText(prefs.getString("arrive_ssid", ""));
            box.addView(ssid);
            String now = currentSsid();
            TextView use = new TextView(this);
            use.setText(now != null ? getString(R.string.arrival_use_current, now) : getString(R.string.arrival_no_wifi));
            use.setTextColor(now != null ? theme.accent | 0xFF000000 : 0x99FFFFFF);
            use.setPadding(0, dp(6), 0, dp(6));
            if (now != null) use.setOnClickListener(v -> ssid.setText(now));
            box.addView(use);
            dialog().setTitle(R.string.arrival).setView(box)
                    .setPositiveButton(R.string.save, (d, w) -> {
                        int p = sp.getSelectedItemPosition();
                        prefs.edit().putString("arrive_entity", p == 0 ? "" : l.get(p - 1)[0])
                                .putString("arrive_ssid", ssid.getText().toString().trim()).apply();
                    })
                    .setNegativeButton(R.string.cancel, null)
                    .show();
        });
    }

    /** Wywoływane co 5 s z nazwą sieci (null = brak Wi-Fi): po wejściu do domowej sieci pokaż przycisk bramy. */
    private void checkArrival(String ssid) {
        String home = prefs.getString("arrive_ssid", ""), ent = prefs.getString("arrive_entity", "");
        if (home.isEmpty()) return;
        boolean gate = !ent.isEmpty() && widgets.ha.configured();
        boolean autoDrive = prefs.getBoolean("auto_drive", false);
        boolean watch = !watchList().isEmpty();
        if (!gate && !autoDrive && !watch) return;
        // Stan zapisany w ustawieniach, więc restart launchera (instalacja, brak pamięci) go nie gubi.
        // arrive_away = od kiedy jesteśmy poza domową siecią (0 = w domu).
        long now = System.currentTimeMillis();
        long away = prefs.getLong("arrive_away", 0);
        if (home.equals(ssid)) {
            if (away > 0) {
                prefs.edit().putLong("arrive_away", 0).apply();
                // krótkie zaniki Wi-Fi to nie powrót do domu
                if (gate && now - away >= ARRIVE_AWAY_MIN) showArrival(ent);
            }
            leaveChecked = false;
            if (autoDriveOn) { // w domu: z powrotem lista aplikacji
                autoDriveOn = false;
                if (panel == 2) setPanel(0);
            }
        } else {
            if (away == 0) prefs.edit().putLong("arrive_away", now).apply();
            if (arrivalBanner != null) hideBanner(arrivalBanner);
            // poza domem przez minutę: panel jazdy (raz — potem użytkownik może go zamknąć)
            // półtorej minuty po wyjeździe: czy w domu nic nie zostało otwarte / włączone
            if (watch && !leaveChecked && away > 0 && now - away >= 90_000) {
                leaveChecked = true;
                updateHome(true);
            }
            if (autoDrive && !autoDriveOn && away > 0 && now - away >= 60_000 && panel == 0 && !editMode) {
                autoDriveOn = true;
                setPanel(2);
            }
        }
    }

    /** ile trzeba być poza domową siecią, żeby powrót pokazał przycisk bramy */
    private static final long ARRIVE_AWAY_MIN = 3 * 60_000;

    /** Duży baner „Otworzyć bramę?” — otwiera dopiero po przytrzymaniu przycisku przez 2 s. */
    private void showArrival(String entity) {
        if (arrivalBanner != null) hideBanner(arrivalBanner);
        LinearLayout b = bannerBox();
        ImageView ic = new ImageView(this);
        ic.setImageResource(entity.contains("gara") ? R.drawable.ic_garage : R.drawable.ic_gate);
        b.addView(ic, new LinearLayout.LayoutParams(dp(56), dp(56)));
        LinearLayout txt = new LinearLayout(this);
        txt.setOrientation(LinearLayout.VERTICAL);
        txt.setPadding(dp(16), 0, dp(8), 0);
        TextView t = new TextView(this);
        t.setText(getString(R.string.arrival_question, widgets.ha.labelOf(entity)));
        t.setTextColor(Color.WHITE);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        txt.addView(t);
        TextView sub = new TextView(this);
        sub.setText(R.string.arrival_sub);
        sub.setTextColor(0xB3FFFFFF);
        txt.addView(sub);
        b.addView(txt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView go = new TextView(this);
        go.setText(R.string.arrival_hold);
        go.setTextColor(Color.WHITE);
        go.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        go.setGravity(Gravity.CENTER);
        go.setPadding(dp(18), 0, dp(18), 0);
        go.setBackground(roundBg(theme.accent, 18));
        b.addView(go, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(64)));
        final long[] start = {0};
        Runnable[] tick = new Runnable[1];
        tick[0] = () -> {
            long left = 2000 - (android.os.SystemClock.uptimeMillis() - start[0]);
            if (start[0] == 0) return;
            if (left <= 0) {
                start[0] = 0;
                go.setText(R.string.sending);
                widgets.ha.run(entity, err -> {
                    Toast.makeText(this, err == null ? getString(R.string.sent) : err, Toast.LENGTH_SHORT).show();
                    hideBanner(b);
                });
                return;
            }
            go.setText(getString(R.string.holding, (int) Math.ceil(left / 1000.0)));
            go.postDelayed(tick[0], 50);
        };
        go.setOnTouchListener((v, e) -> {
            if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) {
                start[0] = android.os.SystemClock.uptimeMillis();
                go.post(tick[0]);
            } else if (e.getActionMasked() == android.view.MotionEvent.ACTION_UP
                    || e.getActionMasked() == android.view.MotionEvent.ACTION_CANCEL) {
                if (start[0] != 0) {
                    start[0] = 0;
                    go.setText(R.string.arrival_hold);
                }
            }
            return true;
        });
        addClose(b);
        arrivalBanner = b;
        banners.addView(b, 0, bannerLp());
        ui.postDelayed(() -> hideBanner(b), 120_000);
    }

    // --- muzyka i powiadomienia

    @Override
    public void onSessionsAccess() {
        ui.post(() -> { if (media != null) media.start(); });
    }

    @Override
    public void onNotification(String pkg, String title, String text) {
        if (!prefs.getBoolean("notif_ha", true) || !pkg.startsWith("io.homeassistant.companion.android")) return;
        ui.post(() -> showBanner(R.drawable.ic_bell, title, text, 20_000));
    }

    private void notifDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24), dp(8), dp(24), 0);
        TextView info = new TextView(this);
        info.setText(R.string.media_info);
        info.setTextColor(0xCCFFFFFF);
        box.addView(info);
        TextView st = new TextView(this);
        boolean on = NotifService.enabled(this);
        st.setText(on ? R.string.access_on : R.string.access_off);
        st.setTextColor(on ? 0xFF81C784 : 0xFFFFB74D);
        st.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        st.setPadding(0, dp(10), 0, dp(6));
        box.addView(st);
        android.widget.CheckBox cb = new android.widget.CheckBox(this);
        cb.setText(R.string.notif_ha);
        cb.setChecked(prefs.getBoolean("notif_ha", true));
        box.addView(cb);
        dialog().setTitle(R.string.media_notif).setView(box)
                .setPositiveButton(R.string.save, (d, w) -> prefs.edit().putBoolean("notif_ha", cb.isChecked()).apply())
                .setNeutralButton(R.string.open_access, (d, w) -> {
                    prefs.edit().putBoolean("notif_ha", cb.isChecked()).apply();
                    openSettings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    // --- banery na wierzchu

    private LinearLayout bannerBox() {
        LinearLayout b = new LinearLayout(this);
        b.setGravity(Gravity.CENTER_VERTICAL);
        b.setPadding(dp(18), dp(14), dp(12), dp(14));
        GradientDrawable g = new GradientDrawable();
        g.setColor(0xF2232733);
        g.setCornerRadius(dp(22));
        g.setStroke(dp(1), 0x33FFFFFF);
        b.setBackground(g);
        b.setElevation(dp(12));
        return b;
    }

    private LinearLayout.LayoutParams bannerLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(10);
        return lp;
    }

    private void addClose(LinearLayout b) {
        ImageView x = new ImageView(this);
        x.setImageResource(R.drawable.ic_close);
        x.setImageTintList(ColorStateList.valueOf(0xCCFFFFFF));
        x.setPadding(dp(10), dp(10), dp(10), dp(10));
        x.setOnClickListener(v -> hideBanner(b));
        LinearLayout.LayoutParams xl = new LinearLayout.LayoutParams(dp(48), dp(48));
        xl.leftMargin = dp(6);
        b.addView(x, xl);
    }

    private void showBanner(int icon, String title, String text, long hideAfter) {
        showBanner(icon, title, text, hideAfter, null, null);
    }

    /** Baner z opcjonalnym przyciskiem akcji (np. „Zainstaluj”). */
    private LinearLayout showBanner(int icon, String title, String text, long hideAfter, String actionLabel, Runnable action) {
        LinearLayout b = bannerBox();
        ImageView ic = new ImageView(this);
        ic.setImageResource(icon);
        ic.setImageTintList(ColorStateList.valueOf(0xFF18BCF2));
        b.addView(ic, new LinearLayout.LayoutParams(dp(40), dp(40)));
        LinearLayout txt = new LinearLayout(this);
        txt.setOrientation(LinearLayout.VERTICAL);
        txt.setPadding(dp(16), 0, dp(8), 0);
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextColor(Color.WHITE);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        txt.addView(t);
        if (text != null && !text.isEmpty()) {
            TextView sub = new TextView(this);
            sub.setText(text);
            sub.setTextColor(0xCCFFFFFF);
            sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            sub.setMaxLines(3);
            txt.addView(sub);
        }
        b.addView(txt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (action != null) {
            TextView go = new TextView(this);
            go.setText(actionLabel);
            go.setTextColor(Color.WHITE);
            go.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
            go.setGravity(Gravity.CENTER);
            go.setPadding(dp(18), 0, dp(18), 0);
            go.setBackground(roundBg(theme.accent, 18));
            go.setOnClickListener(v -> {
                hideBanner(b);
                action.run();
            });
            b.addView(go, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(56)));
        }
        addClose(b);
        while (banners.getChildCount() >= 3) banners.removeViewAt(banners.getChildCount() - 1);
        banners.addView(b, bannerLp());
        if (hideAfter > 0) ui.postDelayed(() -> hideBanner(b), hideAfter);
        return b;
    }

    private void hideBanner(View b) {
        if (b == arrivalBanner) arrivalBanner = null;
        if (b.getParent() == banners) banners.removeView(b);
    }

    // --- kopia ustawień

    private void backupDialog() {
        TextView info = new TextView(this);
        info.setText(R.string.backup_info);
        info.setTextColor(0xCCFFFFFF);
        info.setPadding(dp(24), dp(8), dp(24), 0);
        dialog().setTitle(R.string.backup).setView(info)
                .setPositiveButton(R.string.export, (d, w) -> {
                    Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                            .setType("application/json").putExtra(Intent.EXTRA_TITLE, "auto-launcher-backup.json");
                    try {
                        startActivityForResult(i, REQ_EXPORT);
                    } catch (Exception e) {
                        Toast.makeText(this, R.string.settings_unavailable, Toast.LENGTH_SHORT).show();
                    }
                })
                .setNeutralButton(R.string.import_, (d, w) -> {
                    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                            .setType("*/*");
                    try {
                        startActivityForResult(i, REQ_IMPORT);
                    } catch (Exception e) {
                        Toast.makeText(this, R.string.settings_unavailable, Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void backupResult(int req, Uri uri) {
        try {
            if (req == REQ_EXPORT) {
                try (java.io.OutputStream o = getContentResolver().openOutputStream(uri, "wt")) {
                    o.write(Backup.export(prefs).getBytes("UTF-8"));
                }
                Toast.makeText(this, R.string.backup_saved, Toast.LENGTH_SHORT).show();
            } else {
                java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                }
                int n = Backup.restore(prefs, bo.toString("UTF-8"));
                Toast.makeText(this, getString(R.string.backup_restored, n), Toast.LENGTH_LONG).show();
                recreate();
            }
        } catch (Exception e) {
            Toast.makeText(this, R.string.backup_error, Toast.LENGTH_LONG).show();
        }
    }

    // ---------------------------------------------------------------- aktualizacje z GitHuba

    private String updateVersion, updateUrl;
    /** czeka na zgodę „Instalowanie nieznanych aplikacji” — po powrocie instalacja rusza sama */
    private boolean installPending;

    /** Raz na 12 godzin (jeśli włączone) sprawdza najnowsze wydanie na GitHubie. */
    private void autoUpdateCheck() {
        if (HaPanel.demo || !prefs.getBoolean("update_check", true)) return;
        long now = System.currentTimeMillis();
        if (now - prefs.getLong("update_last", 0) < 12 * 3_600_000L) return;
        prefs.edit().putLong("update_last", now - 11 * 3_600_000L).apply(); // przy błędzie: ponów za godzinę
        Updater.check(this, r -> {
            if (r != null) prefs.edit().putLong("update_last", System.currentTimeMillis()).apply();
            if (r != null && r[0] != null && !r[0].equals(prefs.getString("update_skip", ""))) offerUpdate(r[0], r[1]);
        });
    }

    private String updateError() {
        switch (Updater.lastError) {
            case "clock": return getString(R.string.update_err_clock);
            case "dns": return getString(R.string.update_err_dns);
            case "tls": return getString(R.string.update_err_tls);
            case "timeout": return getString(R.string.update_err_timeout);
            default: return Updater.lastError;
        }
    }

    private void offerUpdate(String version, String url) {
        updateVersion = version;
        updateUrl = url;
        showBanner(R.drawable.ic_download, getString(R.string.update_available, version),
                getString(R.string.update_current, Updater.currentVersion(this)), 0,
                getString(R.string.update_install), this::installUpdate);
    }

    private void installUpdate() {
        if (updateUrl == null) return;
        if (!Updater.ensureInstallAccess(this)) {
            installPending = true;
            Toast.makeText(this, R.string.update_need_access, Toast.LENGTH_LONG).show();
            return;
        }
        installPending = false;
        Toast.makeText(this, getString(R.string.update_downloading, updateVersion), Toast.LENGTH_LONG).show();
        Updater.install(this, updateUrl, err ->
                showBanner(R.drawable.ic_download, getString(R.string.update_failed), err, 20_000));
    }

    private void updateDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24), dp(8), dp(24), 0);
        TextView info = new TextView(this);
        info.setText(getString(R.string.update_info, Updater.currentVersion(this), Updater.REPO));
        info.setTextColor(0xCCFFFFFF);
        box.addView(info);
        android.widget.CheckBox auto = new android.widget.CheckBox(this);
        auto.setText(R.string.update_auto);
        auto.setChecked(prefs.getBoolean("update_check", true));
        box.addView(auto);
        dialog().setTitle(R.string.updates).setView(box)
                .setPositiveButton(R.string.update_check_now, (d, w) -> {
                    prefs.edit().putBoolean("update_check", auto.isChecked()).apply();
                    Toast.makeText(this, R.string.update_checking, Toast.LENGTH_SHORT).show();
                    Updater.check(this, r -> {
                        if (r == null) Toast.makeText(this, getString(R.string.update_no_net) + " — " + updateError(), Toast.LENGTH_LONG).show();
                        else if (r[0] == null) Toast.makeText(this, getString(R.string.update_none, Updater.currentVersion(this)), Toast.LENGTH_LONG).show();
                        else offerUpdate(r[0], r[1]);
                    });
                })
                .setNegativeButton(R.string.close, (d, w) -> prefs.edit().putBoolean("update_check", auto.isChecked()).apply())
                .show();
    }

    // ---------------------------------------------------------------- noc po zachodzie słońca

    private void updateSun() {
        if (prefs.getInt("night_mode", 0) != 3) return;
        widgets.ha.fetchState("sun.sun", st -> {
            if (st == null) return; // brak połączenia — zostaje ostatni znany stan
            boolean down = "below_horizon".equals(st.optString("state"));
            if (down != prefs.getBoolean("sun_down", false)) prefs.edit().putBoolean("sun_down", down).apply();
        });
    }

    // ---------------------------------------------------------------- kalendarz

    private String calendarSummary() {
        String c = prefs.getString("calendar", "");
        return c.equals("off") ? getString(R.string.disabled) : c.isEmpty() ? getString(R.string.calendar_all) : widgets.ha.labelOf(c);
    }

    private void updateCalendar() {
        String c = prefs.getString("calendar", "");
        if (c.equals("off") || !widgets.ha.configured()) {
            calEvents = null;
            calText.setVisibility(View.GONE);
            updateInfoRow();
            return;
        }
        widgets.ha.calendarEvents(c.isEmpty() ? null : c, 7, list -> {
            if (list == null) return; // brak połączenia — zostaje poprzedni stan
            calEvents = list;
            if (list.isEmpty()) calText.setVisibility(View.GONE);
            else {
                org.json.JSONObject e = list.get(0);
                calText.setText("📅 " + eventWhen(e, false) + "  " + e.optString("summary"));
                calText.setVisibility(View.VISIBLE);
            }
            updateInfoRow();
        });
    }

    /** „14:30”, „jutro”, „pt. 9:00”, „teraz”. */
    private String eventWhen(org.json.JSONObject e, boolean full) {
        java.time.ZoneId z = java.time.ZoneId.systemDefault();
        long st = e.optLong("_start"), now = System.currentTimeMillis();
        boolean allDay = e.optBoolean("_allday");
        java.time.ZonedDateTime t = java.time.Instant.ofEpochMilli(st).atZone(z);
        java.time.LocalDate today = java.time.LocalDate.now(z);
        long days = java.time.temporal.ChronoUnit.DAYS.between(today, t.toLocalDate());
        String time = String.format(java.util.Locale.ROOT, "%d:%02d", t.getHour(), t.getMinute());
        if (st <= now && !allDay) return getString(R.string.now_);
        String day = days <= 0 ? getString(R.string.today) : days == 1 ? getString(R.string.tomorrow)
                : t.getDayOfWeek().getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.getDefault());
        if (allDay) return day;
        return days <= 0 && !full ? time : day + " " + time;
    }

    private void calendarDialog() {
        if (calEvents == null || calEvents.isEmpty()) {
            calendarPickDialog();
            return;
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24), dp(4), dp(24), 0);
        for (org.json.JSONObject e : calEvents) {
            LinearLayout r = new LinearLayout(this);
            r.setPadding(0, dp(6), 0, dp(6));
            TextView w = new TextView(this);
            w.setText(eventWhen(e, true));
            w.setTextColor(0xB3FFFFFF);
            w.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            r.addView(w, new LinearLayout.LayoutParams(dp(130), ViewGroup.LayoutParams.WRAP_CONTENT));
            TextView t = new TextView(this);
            String cal = e.optString("_cal");
            t.setText(e.optString("summary") + (cal.isEmpty() ? "" : "   ·  " + cal));
            t.setTextColor(Color.WHITE);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            r.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            box.addView(r);
        }
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(box);
        dialog().setTitle(R.string.calendar).setView(sv)
                .setNeutralButton(R.string.calendar_choose, (d, w) -> calendarPickDialog())
                .setNegativeButton(R.string.close, null).show();
    }

    private void calendarPickDialog() {
        if (!widgets.ha.configured()) {
            Toast.makeText(this, R.string.weather_need_ha, Toast.LENGTH_LONG).show();
            return;
        }
        widgets.ha.fetchEntities(new String[]{"calendar"}, false, l -> {
            List<String> labels = new ArrayList<>(), ids = new ArrayList<>();
            labels.add(getString(R.string.calendar_all));
            ids.add("");
            labels.add(getString(R.string.disabled));
            ids.add("off");
            for (String[] c : l) {
                labels.add(c[1]);
                ids.add(c[0]);
            }
            int sel = Math.max(0, ids.indexOf(prefs.getString("calendar", "")));
            dialog().setTitle(R.string.calendar)
                    .setSingleChoiceItems(labels.toArray(new String[0]), sel, (d, w) -> {
                        prefs.edit().putString("calendar", ids.get(w)).apply();
                        d.dismiss();
                        updateCalendar();
                    })
                    .setNegativeButton(R.string.cancel, null).show();
        });
    }

    private void updateInfoRow() {
        infoRow.setVisibility(homeText.getVisibility() == View.VISIBLE || calText.getVisibility() == View.VISIBLE
                ? View.VISIBLE : View.GONE);
    }

    // ---------------------------------------------------------------- stan domu

    private List<String> watchList() {
        List<String> l = new ArrayList<>();
        for (String s : prefs.getString("home_watch", "").split(",")) if (!s.trim().isEmpty()) l.add(s.trim());
        return l;
    }

    /** Czy stan encji oznacza „coś otwarte / włączone / niezabezpieczone”. */
    static boolean homeProblem(String id, String st) {
        String d = id.substring(0, Math.max(0, id.indexOf('.')));
        switch (d) {
            case "binary_sensor": case "light": case "switch": case "input_boolean": case "fan":
                return st.equals("on");
            case "cover":
                return st.equals("open") || st.equals("opening");
            case "lock":
                return st.equals("unlocked") || st.equals("open") || st.equals("opening") || st.equals("jammed");
            case "alarm_control_panel":
                return st.equals("disarmed");
            default:
                return false;
        }
    }

    private static String nameOf(String id, org.json.JSONObject st) {
        org.json.JSONObject at = st != null ? st.optJSONObject("attributes") : null;
        return at != null ? at.optString("friendly_name", id) : id;
    }

    private java.util.Map<String, org.json.JSONObject> homeStates;

    private void updateHome(boolean leaving) {
        List<String> ids = watchList();
        if (ids.isEmpty() || !widgets.ha.configured()) {
            homeText.setVisibility(View.GONE);
            updateInfoRow();
            return;
        }
        widgets.ha.fetchStates(ids, map -> {
            if (map == null) return;
            homeStates = map;
            List<String> bad = new ArrayList<>();
            for (String id : ids) {
                org.json.JSONObject st = map.get(id);
                if (st != null && homeProblem(id, st.optString("state"))) bad.add(nameOf(id, st));
            }
            homeText.setText(bad.isEmpty() ? "🏠 ✓" : bad.size() == 1 ? "⚠ " + bad.get(0) : "⚠ " + getString(R.string.home_open_n, bad.size()));
            homeText.setTextColor(bad.isEmpty() ? 0xFF81C784 : 0xFFFFB74D);
            homeText.setVisibility(View.VISIBLE);
            updateInfoRow();
            if (leaving && !bad.isEmpty())
                showBanner(R.drawable.ic_warning, getString(R.string.home_left_open), TextUtils.join(", ", bad), 180_000,
                        getString(R.string.home_show), this::homeDialog);
        });
    }

    private void homeDialog() {
        List<String> ids = watchList();
        if (ids.isEmpty()) {
            homeWatchDialog();
            return;
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24), dp(4), dp(24), 0);
        for (String id : ids) {
            org.json.JSONObject st = homeStates != null ? homeStates.get(id) : null;
            String state = st != null ? st.optString("state") : "?";
            boolean bad = st != null && homeProblem(id, state);
            TextView t = new TextView(this);
            t.setText((bad ? "⚠  " : "✓  ") + nameOf(id, st) + "   ·  " + stateLabel(state));
            t.setTextColor(bad ? 0xFFFFB74D : st == null ? 0x99FFFFFF : 0xFFC8E6C9);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
            t.setPadding(0, dp(6), 0, dp(6));
            box.addView(t);
        }
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(box);
        dialog().setTitle(R.string.home_status).setView(sv)
                .setNeutralButton(R.string.home_choose, (d, w) -> homeWatchDialog())
                .setNegativeButton(R.string.close, null).show();
        updateHome(false);
    }

    private String stateLabel(String s) {
        switch (s) {
            case "on": return getString(R.string.st_on);
            case "off": return getString(R.string.st_off);
            case "open": case "opening": return getString(R.string.hs_open);
            case "closed": case "closing": return getString(R.string.hs_closed);
            case "locked": return getString(R.string.st_locked);
            case "unlocked": return getString(R.string.st_unlocked);
            case "disarmed": return getString(R.string.st_disarmed);
            case "unavailable": case "unknown": case "?": return getString(R.string.st_unavailable);
            default: return s.startsWith("armed") ? getString(R.string.st_armed) : s;
        }
    }

    private void homeWatchDialog() {
        if (!widgets.ha.configured()) {
            Toast.makeText(this, R.string.weather_need_ha, Toast.LENGTH_LONG).show();
            return;
        }
        widgets.ha.fetchEntities(new String[]{"binary_sensor", "cover", "lock", "alarm_control_panel", "light", "switch", "input_boolean"}, false, l -> {
            java.util.Set<String> sel = new java.util.LinkedHashSet<>(watchList());
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(dp(20), dp(4), dp(20), 0);
            TextView info = new TextView(this);
            info.setText(R.string.home_info);
            info.setTextColor(0xCCFFFFFF);
            box.addView(info);
            android.widget.EditText search = new android.widget.EditText(this);
            search.setHint(R.string.search);
            search.setSingleLine(true);
            box.addView(search);
            LinearLayout list = new LinearLayout(this);
            list.setOrientation(LinearLayout.VERTICAL);
            List<android.widget.CheckBox> boxes = new ArrayList<>();
            // zaznaczone na górze
            List<String[]> items = new ArrayList<>(l);
            items.sort((a, b) -> Boolean.compare(!sel.contains(a[0]), !sel.contains(b[0])));
            for (String[] it : items) {
                android.widget.CheckBox cb = new android.widget.CheckBox(this);
                cb.setText(it[1] + "\n" + it[0]);
                cb.setTag(it[0]);
                cb.setChecked(sel.contains(it[0]));
                cb.setOnCheckedChangeListener((v, on) -> {
                    if (on) sel.add(it[0]);
                    else sel.remove(it[0]);
                });
                boxes.add(cb);
                list.addView(cb);
            }
            search.addTextChangedListener(new android.text.TextWatcher() {
                public void beforeTextChanged(CharSequence q, int a, int b, int c) {}
                public void onTextChanged(CharSequence q, int a, int b, int c) {}
                public void afterTextChanged(android.text.Editable q) {
                    String f = q.toString().toLowerCase(java.util.Locale.ROOT);
                    for (android.widget.CheckBox cb : boxes)
                        cb.setVisibility(cb.getText().toString().toLowerCase(java.util.Locale.ROOT).contains(f) ? View.VISIBLE : View.GONE);
                }
            });
            android.widget.ScrollView sv = new android.widget.ScrollView(this);
            sv.addView(list);
            box.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(260)));
            dialog().setTitle(R.string.home_status).setView(box)
                    .setPositiveButton(R.string.save, (d, w) -> {
                        prefs.edit().putString("home_watch", TextUtils.join(",", sel)).apply();
                        updateHome(false);
                    })
                    .setNegativeButton(R.string.cancel, null).show();
        });
    }

    // ---------------------------------------------------------------- zużycie danych

    /** Liczy dane w tym miesiącu (poza domem / w domu); zwraca dopisek do linii Wi-Fi albo "". */
    private String trackData(String ssid) {
        long tot = android.net.TrafficStats.getTotalRxBytes() + android.net.TrafficStats.getTotalTxBytes();
        if (tot < 0) return "";
        java.util.Calendar c = java.util.Calendar.getInstance();
        int month = c.get(java.util.Calendar.YEAR) * 100 + c.get(java.util.Calendar.MONTH) + 1;
        long away = prefs.getLong("data_away", 0), home = prefs.getLong("data_home", 0);
        if (prefs.getInt("data_month", 0) != month) away = home = 0;
        long last = prefs.getLong("data_last", -1);
        long delta = last < 0 ? 0 : tot >= last ? tot - last : tot; // licznik zeruje się po restarcie
        String homeSsid = prefs.getString("arrive_ssid", "");
        boolean atHome = !homeSsid.isEmpty() && homeSsid.equals(ssid);
        if (atHome) home += delta;
        else away += delta;
        prefs.edit().putInt("data_month", month).putLong("data_last", tot)
                .putLong("data_away", away).putLong("data_home", home).apply();
        return "   ↕ " + bytes(homeSsid.isEmpty() ? away + home : away);
    }

    private static String bytes(long b) {
        if (b < 1024L * 1024 * 1024) return (b / (1024 * 1024)) + " MB";
        return String.format(java.util.Locale.getDefault(), "%.1f GB", b / (1024.0 * 1024 * 1024));
    }

    // ---------------------------------------------------------------- kopia w Home Assistant

    private static final String CLOUD_KEY = "auto_launcher_backup";
    private boolean cloudBusy;

    private String cloudSummary() {
        long t = prefs.getLong("cloud_last", 0);
        if (!prefs.getBoolean("cloud_auto", true) && t == 0) return getString(R.string.disabled);
        return t == 0 ? getString(R.string.cloud_never)
                : getString(R.string.cloud_saved, android.text.format.DateFormat.getDateFormat(this).format(new java.util.Date(t))
                + " " + android.text.format.DateFormat.getTimeFormat(this).format(new java.util.Date(t)));
    }

    /** Zapisuje ustawienia (bez połączenia z HA) w danych użytkownika HA. manual = zawsze, inaczej tylko po zmianie. */
    private void cloudBackup(boolean manual, Runnable done) {
        if (HaPanel.demo || cloudBusy || !widgets.ha.configured()) return;
        if (!manual && !prefs.getBoolean("cloud_auto", true)) return;
        String json;
        try {
            json = Backup.export(prefs, Backup::connectionKey);
        } catch (Exception e) {
            return;
        }
        int hash = json.hashCode();
        if (!manual && hash == prefs.getInt("cloud_hash", 0)) return;
        cloudBusy = true;
        String ver = Updater.currentVersion(this);
        new Thread(() -> {
            String err = null;
            try {
                org.json.JSONObject v = new org.json.JSONObject().put("saved", System.currentTimeMillis())
                        .put("device", android.os.Build.MODEL).put("version", ver).put("data", json);
                widgets.ha.ws(new org.json.JSONObject().put("type", "frontend/set_user_data").put("key", CLOUD_KEY).put("value", v));
            } catch (Exception e) {
                err = e.getMessage() != null ? e.getMessage() : e.toString();
            }
            String er = err;
            ui.post(() -> {
                cloudBusy = false;
                if (er == null) prefs.edit().putInt("cloud_hash", hash).putLong("cloud_last", System.currentTimeMillis()).apply();
                if (manual) Toast.makeText(this, er == null ? getString(R.string.cloud_done) : getString(R.string.cloud_error, er), Toast.LENGTH_LONG).show();
                if (done != null) done.run();
            });
        }).start();
    }

    private void cloudDialog() {
        if (!widgets.ha.configured()) {
            Toast.makeText(this, R.string.weather_need_ha, Toast.LENGTH_LONG).show();
            return;
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24), dp(8), dp(24), 0);
        TextView info = new TextView(this);
        info.setText(getString(R.string.cloud_info) + "\n\n" + cloudSummary());
        info.setTextColor(0xCCFFFFFF);
        box.addView(info);
        android.widget.CheckBox auto = new android.widget.CheckBox(this);
        auto.setText(R.string.cloud_auto);
        auto.setChecked(prefs.getBoolean("cloud_auto", true));
        box.addView(auto);
        dialog().setTitle(R.string.cloud_backup).setView(box)
                .setPositiveButton(R.string.cloud_save_now, (d, w) -> {
                    prefs.edit().putBoolean("cloud_auto", auto.isChecked()).apply();
                    cloudBackup(true, null);
                })
                .setNeutralButton(R.string.cloud_restore, (d, w) -> {
                    prefs.edit().putBoolean("cloud_auto", auto.isChecked()).apply();
                    cloudRestore();
                })
                .setNegativeButton(R.string.close, (d, w) -> prefs.edit().putBoolean("cloud_auto", auto.isChecked()).apply())
                .show();
    }

    private void cloudRestore() {
        new Thread(() -> {
            org.json.JSONObject v = null;
            String err = null;
            try {
                Object r = widgets.ha.ws(new org.json.JSONObject().put("type", "frontend/get_user_data").put("key", CLOUD_KEY));
                if (r instanceof org.json.JSONObject) v = ((org.json.JSONObject) r).optJSONObject("value");
            } catch (Exception e) {
                err = e.getMessage() != null ? e.getMessage() : e.toString();
            }
            org.json.JSONObject val = v;
            String er = err;
            ui.post(() -> {
                if (er != null) {
                    Toast.makeText(this, getString(R.string.cloud_error, er), Toast.LENGTH_LONG).show();
                    return;
                }
                if (val == null || !val.has("data")) {
                    Toast.makeText(this, R.string.cloud_none, Toast.LENGTH_LONG).show();
                    return;
                }
                java.util.Date when = new java.util.Date(val.optLong("saved"));
                String desc = android.text.format.DateFormat.getDateFormat(this).format(when) + " "
                        + android.text.format.DateFormat.getTimeFormat(this).format(when)
                        + " · " + val.optString("device") + " · " + val.optString("version");
                dialog().setTitle(R.string.cloud_restore)
                        .setMessage(getString(R.string.cloud_restore_ask, desc))
                        .setPositiveButton(R.string.cloud_restore, (d, w) -> {
                            try {
                                Backup.restore(prefs, val.getString("data"), Backup::connectionKey);
                                prefs.edit().putInt("cloud_hash", 0).apply();
                                recreate();
                            } catch (Exception e) {
                                Toast.makeText(this, getString(R.string.cloud_error, String.valueOf(e.getMessage())), Toast.LENGTH_LONG).show();
                            }
                        })
                        .setNegativeButton(R.string.cancel, null).show();
            });
        }).start();
    }

    // ---------------------------------------------------------------- profile

    /** Klucze, które nie należą do profilu: połączenie z HA, same profile i kopia w HA. */
    private static boolean notInProfile(String k) {
        return Backup.connectionKey(k) || k.equals("profiles") || k.equals("profile_current") || k.equals("cloud_auto");
    }

    private org.json.JSONObject profiles() {
        try {
            return new org.json.JSONObject(prefs.getString("profiles", "{}"));
        } catch (Exception e) {
            return new org.json.JSONObject();
        }
    }

    private String profileLabel(String key) {
        return key.isEmpty() ? getString(R.string.profile_default) : key;
    }

    private void profilesDialog() {
        org.json.JSONObject ps = profiles();
        String cur = prefs.getString("profile_current", "");
        List<String> keys = new ArrayList<>();
        keys.add("");
        for (java.util.Iterator<String> it = ps.keys(); it.hasNext(); ) {
            String k = it.next();
            if (!k.isEmpty()) keys.add(k);
        }
        if (!cur.isEmpty() && !keys.contains(cur)) keys.add(cur);
        String[] labels = new String[keys.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = profileLabel(keys.get(i));
        android.app.AlertDialog.Builder b = dialog().setTitle(R.string.profiles)
                .setSingleChoiceItems(labels, keys.indexOf(cur), (d, w) -> {
                    d.dismiss();
                    if (!keys.get(w).equals(cur)) switchProfile(keys.get(w));
                })
                .setPositiveButton(R.string.profile_new, (d, w) -> newProfileDialog())
                .setNegativeButton(R.string.cancel, null);
        if (!cur.isEmpty()) b.setNeutralButton(R.string.profile_delete, (d, w) ->
                dialog().setTitle(R.string.profile_delete)
                        .setMessage(getString(R.string.profile_delete_ask, cur))
                        .setPositiveButton(R.string.profile_delete, (d2, w2) -> deleteProfile(cur))
                        .setNegativeButton(R.string.cancel, null).show());
        b.show();
    }

    private void newProfileDialog() {
        android.widget.EditText name = new android.widget.EditText(this);
        name.setSingleLine(true);
        name.setHint(R.string.profile_name);
        LinearLayout box = new LinearLayout(this);
        box.setPadding(dp(24), dp(8), dp(24), 0);
        box.addView(name, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView info = new TextView(this);
        dialog().setTitle(R.string.profile_new).setMessage(R.string.profile_new_info).setView(box)
                .setPositiveButton(R.string.save, (d, w) -> {
                    String n = name.getText().toString().trim();
                    org.json.JSONObject ps = profiles();
                    if (n.isEmpty() || ps.has(n) || n.equals(getString(R.string.profile_default))) {
                        Toast.makeText(this, R.string.profile_name_taken, Toast.LENGTH_LONG).show();
                        return;
                    }
                    try {
                        String snap = Backup.export(prefs, MainActivity::notInProfile);
                        ps.put(prefs.getString("profile_current", ""), snap).put(n, snap);
                        prefs.edit().putString("profiles", ps.toString()).putString("profile_current", n).apply();
                        Toast.makeText(this, getString(R.string.profile_active, n), Toast.LENGTH_LONG).show();
                    } catch (Exception e) {
                        Toast.makeText(this, String.valueOf(e.getMessage()), Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton(R.string.cancel, null).show();
    }

    /** Zapamiętuje bieżący układ w jego profilu i wczytuje wybrany. */
    private void switchProfile(String target) {
        try {
            org.json.JSONObject ps = profiles();
            ps.put(prefs.getString("profile_current", ""), Backup.export(prefs, MainActivity::notInProfile));
            String data = ps.optString(target, "");
            if (!data.isEmpty()) Backup.restore(prefs, data, MainActivity::notInProfile);
            prefs.edit().putString("profiles", ps.toString()).putString("profile_current", target).commit();
            Toast.makeText(this, getString(R.string.profile_active, profileLabel(target)), Toast.LENGTH_SHORT).show();
            recreate();
        } catch (Exception e) {
            Toast.makeText(this, String.valueOf(e.getMessage()), Toast.LENGTH_LONG).show();
        }
    }

    private void deleteProfile(String name) {
        try {
            org.json.JSONObject ps = profiles();
            ps.remove(name);
            String data = ps.optString("", "");
            if (!data.isEmpty()) Backup.restore(prefs, data, MainActivity::notInProfile);
            prefs.edit().putString("profiles", ps.toString()).putString("profile_current", "").commit();
            recreate();
        } catch (Exception e) {
            Toast.makeText(this, String.valueOf(e.getMessage()), Toast.LENGTH_LONG).show();
        }
    }

    // ---------------------------------------------------------------- głos (Assist)

    @Override
    public void assistReply(String command, String reply, boolean error) {
        showBanner(R.drawable.ic_mic, "„" + command + "”", error ? getString(R.string.assist_error, reply) : reply, 15_000);
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        if (req == Assist.REQ_MIC && assist != null)
            assist.onPermission(res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED);
    }

    // ---------------------------------------------------------------- tryb jazdy automatycznie

    private void autoDriveDialog() {
        TextView info = new TextView(this);
        info.setText(prefs.getString("arrive_ssid", "").isEmpty() ? R.string.auto_drive_need_ssid : R.string.auto_drive_info);
        info.setTextColor(0xCCFFFFFF);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24), dp(8), dp(24), 0);
        box.addView(info);
        android.widget.CheckBox cb = new android.widget.CheckBox(this);
        cb.setText(R.string.auto_drive);
        cb.setChecked(prefs.getBoolean("auto_drive", false));
        box.addView(cb);
        dialog().setTitle(R.string.auto_drive).setView(box)
                .setPositiveButton(R.string.save, (d, w) -> prefs.edit().putBoolean("auto_drive", cb.isChecked()).apply())
                .setNeutralButton(R.string.arrival_ssid, (d, w) -> {
                    prefs.edit().putBoolean("auto_drive", cb.isChecked()).apply();
                    arrivalDialog();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    // ---------------------------------------------------------------- po uruchomieniu boksu

    private String startupSummary() {
        boolean music = prefs.getBoolean("start_music", false);
        String app = prefs.getString("start_app", "");
        AppItem a = app.isEmpty() ? null : app(app);
        if (!music && a == null) return getString(R.string.disabled);
        String s = music ? getString(R.string.start_music) : "";
        if (a != null) s += (s.isEmpty() ? "" : " + ") + a.label;
        return s;
    }

    /** Raz po starcie urządzenia (launcher uruchomiony w ciągu 5 minut od włączenia): aplikacja i muzyka. */
    private void startupActions() {
        long up = android.os.SystemClock.elapsedRealtime();
        long boot = (System.currentTimeMillis() - up) / 60_000; // minuta włączenia — identyfikator startu
        boolean force = HaPanel.demo && getIntent().getBooleanExtra("boot", false);
        if (!force && (up > 5 * 60_000 || prefs.getLong("start_boot", 0) == boot)) return;
        prefs.edit().putLong("start_boot", boot).apply();
        AppItem a = prefs.getString("start_app", "").isEmpty() ? null : app(prefs.getString("start_app", ""));
        if (a != null) launch(a);
        if (prefs.getBoolean("start_music", false)) {
            // przycisk „odtwórz” trafia do ostatnio używanej aplikacji muzycznej
            ui.postDelayed(() -> {
                android.media.AudioManager am = (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
                am.dispatchMediaKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_MEDIA_PLAY));
                am.dispatchMediaKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_MEDIA_PLAY));
            }, a != null ? 6000 : 2000);
        }
    }

    private void startupDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24), dp(8), dp(24), 0);
        TextView info = new TextView(this);
        info.setText(R.string.startup_info);
        info.setTextColor(0xCCFFFFFF);
        box.addView(info);
        android.widget.CheckBox music = new android.widget.CheckBox(this);
        music.setText(R.string.start_music);
        music.setChecked(prefs.getBoolean("start_music", false));
        box.addView(music);
        box.addView(caption(R.string.start_app));
        List<AppItem> apps = new ArrayList<>(all);
        List<String> labels = new ArrayList<>();
        labels.add(getString(R.string.disabled));
        int sel = 0;
        for (int i = 0; i < apps.size(); i++) {
            labels.add(apps.get(i).label);
            if (apps.get(i).key().equals(prefs.getString("start_app", ""))) sel = i + 1;
        }
        android.widget.Spinner sp = new android.widget.Spinner(this, android.widget.Spinner.MODE_DIALOG);
        sp.setAdapter(new android.widget.ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, labels));
        sp.setSelection(sel);
        box.addView(sp);
        dialog().setTitle(R.string.startup).setView(box)
                .setPositiveButton(R.string.save, (d, w) -> {
                    int p = sp.getSelectedItemPosition();
                    prefs.edit().putBoolean("start_music", music.isChecked())
                            .putString("start_app", p == 0 ? "" : apps.get(p - 1).key()).apply();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    // ---------------------------------------------------------------- wygaszacz

    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent e) {
        lastTouch = System.currentTimeMillis();
        if (saver != null) {
            if (e.getActionMasked() == android.view.MotionEvent.ACTION_UP) hideSaver();
            return true; // dotknięcie tylko budzi, nie klika w to, co pod spodem
        }
        return super.dispatchTouchEvent(e);
    }

    private String saverSummary() {
        int m = prefs.getInt("saver_min", 0);
        return m == 0 ? getString(R.string.disabled) : getString(R.string.saver_after, m);
    }

    private void checkSaver() {
        int m = prefs.getInt("saver_min", 0);
        if (saver != null) { // co minutę lekko przesuwa treść, żeby ekran się nie wypalał
            if (ticks % 12 == 0 && saver instanceof ViewGroup && ((ViewGroup) saver).getChildCount() > 0) {
                View c = ((ViewGroup) saver).getChildAt(0);
                c.setTranslationX((float) ((Math.random() - 0.5) * dp(240)));
                c.setTranslationY((float) ((Math.random() - 0.5) * dp(80)));
            }
            return;
        }
        if (m <= 0 || !hasWindowFocus()) return; // okno dialogowe na wierzchu — nie przeszkadzaj
        if (System.currentTimeMillis() - lastTouch >= m * 60_000L) showSaver();
    }

    private void showSaver() {
        android.widget.FrameLayout root = (android.widget.FrameLayout) banners.getParent();
        android.widget.FrameLayout bg = new android.widget.FrameLayout(this); // pełne czarne tło
        bg.setBackgroundColor(0xFF000000);
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setGravity(Gravity.CENTER_HORIZONTAL);
        bg.addView(v, new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        TextClock clock = new TextClock(this);
        clock.setFormat24Hour("HH:mm");
        clock.setFormat12Hour("HH:mm");
        clock.setTextColor(Color.WHITE);
        clock.setTextSize(TypedValue.COMPLEX_UNIT_SP, 150);
        clock.setTypeface(Typeface.create("sans-serif-thin", Typeface.NORMAL));
        clock.setIncludeFontPadding(false);
        v.addView(clock);
        TextClock date = new TextClock(this);
        String p = android.text.format.DateFormat.getBestDateTimePattern(
                getResources().getConfiguration().getLocales().get(0), "EEEEdMMMM");
        date.setFormat24Hour(p);
        date.setFormat12Hour(p);
        date.setTextColor(0xB3FFFFFF);
        date.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        v.addView(date);
        if (weatherText.getVisibility() == View.VISIBLE) {
            TextView w = new TextView(this);
            w.setText(weatherText.getText());
            w.setTextColor(0xB3FFFFFF);
            w.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
            w.setPadding(0, dp(10), 0, 0);
            v.addView(w);
        }
        String song = media != null ? media.nowPlaying() : null;
        if (song != null) {
            TextView t = new TextView(this);
            t.setText("♪  " + song);
            t.setTextColor(0x99FFFFFF);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
            t.setPadding(0, dp(18), 0, 0);
            v.addView(t);
        }
        for (int i = 0; i < v.getChildCount(); i++) ((TextView) v.getChildAt(i)).setGravity(Gravity.CENTER);
        v.setAlpha(nightApplied ? 0.45f : 0.9f); // nocą przyciemniony (tylko treść, tło zostaje czarne)
        saver = bg;
        root.addView(bg, new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void hideSaver() {
        if (saver != null && saver.getParent() != null) ((ViewGroup) saver.getParent()).removeView(saver);
        saver = null;
    }

    private void saverDialog() {
        int[] mins = {0, 2, 5, 10, 20};
        String[] labels = new String[mins.length];
        int cur = prefs.getInt("saver_min", 0), sel = 0;
        for (int i = 0; i < mins.length; i++) {
            labels[i] = mins[i] == 0 ? getString(R.string.disabled) : getString(R.string.saver_after, mins[i]);
            if (mins[i] == cur) sel = i;
        }
        dialog().setTitle(R.string.saver)
                .setSingleChoiceItems(labels, sel, (d, w) -> {
                    prefs.edit().putInt("saver_min", mins[w]).apply();
                    d.dismiss();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    // ---------------------------------------------------------------- ostrzeżenia: temperatura i pamięć

    private void healthCheck(int temp, long availMem) {
        long now = System.currentTimeMillis();
        if (now - lastHealthWarn < 15 * 60_000L) return;
        boolean hot = temp >= 85, low = availMem < 300L * 1024 * 1024;
        if (!hot && !low) return;
        lastHealthWarn = now;
        String title = getString(hot ? R.string.warn_hot : R.string.warn_memory);
        String text = hot ? getString(R.string.warn_hot_text, temp) : getString(R.string.warn_memory_text, gb(availMem));
        showBanner(R.drawable.ic_warning, title, text, 30_000, getString(R.string.recents), () -> setPanel(3));
    }

    // ---------------------------------------------------------------- prognoza pogody

    private void forecastDialog() {
        String w = prefs.getString("weather", "");
        if (w.isEmpty()) w = weatherAuto;
        if (w == null || w.isEmpty() || w.equals("off")) return;
        final String entity = w;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(4), dp(16), 0);
        LinearLayout tabs = new LinearLayout(this);
        TextView hourly = tab(R.string.forecast_hourly), daily = tab(R.string.forecast_daily);
        tabs.addView(hourly);
        tabs.addView(daily);
        box.addView(tabs);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.HORIZONTAL);
        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this);
        hs.addView(list);
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(dp(900), ViewGroup.LayoutParams.WRAP_CONTENT);
        hl.topMargin = dp(10);
        box.addView(hs, hl);
        java.util.function.Consumer<String> load = type -> {
            hourly.setBackground(roundBg(type.equals("hourly") ? theme.accent : 0x26FFFFFF, 16));
            daily.setBackground(roundBg(type.equals("daily") ? theme.accent : 0x26FFFFFF, 16));
            list.removeAllViews();
            list.addView(caption(R.string.update_checking_short));
            widgets.ha.forecast(entity, type, arr -> {
                list.removeAllViews();
                if (arr == null || arr.length() == 0) {
                    list.addView(caption(R.string.forecast_none));
                    return;
                }
                for (int i = 0; i < Math.min(arr.length(), type.equals("hourly") ? 12 : 7); i++)
                    list.addView(forecastCell(arr.optJSONObject(i), type.equals("hourly")));
            });
        };
        hourly.setOnClickListener(v -> load.accept("hourly"));
        daily.setOnClickListener(v -> load.accept("daily"));
        load.accept("hourly");
        dialog().setTitle(weatherText.getText()).setView(box).setNegativeButton(R.string.close, null).show();
    }

    private TextView tab(int text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(Color.WHITE);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        t.setPadding(dp(18), dp(8), dp(18), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(8);
        t.setLayoutParams(lp);
        return t;
    }

    private View forecastCell(org.json.JSONObject f, boolean hourly) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setGravity(Gravity.CENTER_HORIZONTAL);
        c.setPadding(dp(10), dp(10), dp(10), dp(10));
        c.setBackground(roundBg(0x1FFFFFFF, 16));
        String when = "";
        try {
            java.time.ZonedDateTime t = java.time.OffsetDateTime.parse(f.optString("datetime"))
                    .atZoneSameInstant(java.time.ZoneId.systemDefault());
            when = hourly ? String.format(java.util.Locale.ROOT, "%02d:00", t.getHour())
                    : t.getDayOfWeek().getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.getDefault());
        } catch (Exception ignored) {
        }
        String[] in = widgets.ha.cond(f.optString("condition"));
        TextView a = new TextView(this);
        a.setText(when);
        a.setTextColor(0xB3FFFFFF);
        a.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        c.addView(a);
        TextView ic = new TextView(this);
        ic.setText(in != null ? in[0] : "•");
        ic.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        ic.setPadding(0, dp(4), 0, dp(4));
        c.addView(ic);
        TextView t = new TextView(this);
        String temp = f.has("temperature") ? Math.round(f.optDouble("temperature")) + "°" : "";
        if (!hourly && f.has("templow")) temp += " / " + Math.round(f.optDouble("templow")) + "°";
        t.setText(temp);
        t.setTextColor(Color.WHITE);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        c.addView(t);
        if (f.has("precipitation_probability") && f.optInt("precipitation_probability") > 0) {
            TextView p = new TextView(this);
            p.setText("💧 " + f.optInt("precipitation_probability") + "%");
            p.setTextColor(0xFF81D4FA);
            p.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            c.addView(p);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(92), ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(8);
        c.setLayoutParams(lp);
        return c;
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
                h.controls.setGravity(Gravity.CENTER);
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(34));
                clp.topMargin = dp(6);
                tile.addView(h.controls, clp);
                h.star = ctrl(h.controls, R.drawable.ic_star_outline, getString(R.string.favorites), v -> toggleFav(shown.get(nh.pos).key()));
                h.hide = ctrl(h.controls, R.drawable.ic_eye, getString(R.string.hide), v -> toggleHidden(shown.get(nh.pos).key()));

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
                h.star.setImageResource(fav ? R.drawable.ic_star : R.drawable.ic_star_outline);
                h.star.setImageTintList(ColorStateList.valueOf(fav ? 0xFFFFD54F : Color.WHITE));
                h.hide.setImageResource(hid ? R.drawable.ic_eye_off : R.drawable.ic_eye);
                h.hide.setImageTintList(ColorStateList.valueOf(hid ? 0xFFFF8A80 : Color.WHITE));
            }
            tile.setAlpha(pos == dragPos ? 0.15f : hid ? 0.4f : 1f);
            return tile;
        }
    }
}
