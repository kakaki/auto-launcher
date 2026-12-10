package pl.kakaki.autolauncher;

import android.app.ActivityManager;
import android.app.AppOpsManager;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.provider.Settings;
import android.text.TextUtils;
import android.text.format.Formatter;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Ostatnie aplikacje: przełączanie i zamykanie.
 *
 * Okno „ostatnich” w Androidzie 10+ należy do domyślnego launchera (Launcher3/Quickstep), więc gdy
 * jest wyłączony, systemowy przycisk nic nie robi. Zwykła aplikacja nie dostaje listy zadań innych
 * aplikacji — dlatego lista pochodzi ze statystyk użycia (uprawnienie „Dostęp do użytkowania”),
 * a zamykanie to killBackgroundProcesses (działa dla aplikacji w tle; tej na pierwszym planie,
 * np. grającej muzyki z usługą, system nie pozwala zamknąć).
 */
class RecentsPanel {
    private static final long WINDOW = 24L * 3600_000;
    private static final int MAX = 18;
    /** zamknięte przez użytkownika: pakiet → kiedy; znikają z listy, dopóki nie zostaną znowu użyte */
    private static final Map<String, Long> closed = new HashMap<>();

    private final MainActivity act;
    private final DrivePanel.Host host;
    private final int accent;
    private final Handler ui = new Handler(Looper.getMainLooper());
    final LinearLayout view;
    private final List<MainActivity.AppItem> items = new ArrayList<>();
    private final Map<String, Long> lastUsed = new HashMap<>();
    /** wywoływane po zmianie listy (nagłówek z liczbą) */
    Runnable onChanged;

    RecentsPanel(MainActivity act, DrivePanel.Host host, int accent) {
        this.act = act;
        this.host = host;
        this.accent = accent;
        view = new LinearLayout(act);
        view.setOrientation(LinearLayout.VERTICAL);
    }

    int count() {
        return items.size();
    }

    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, act.getResources().getDisplayMetrics());
    }

    private GradientDrawable bg(int color, float r) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(r));
        return g;
    }

    static boolean hasAccess(Context c) {
        AppOpsManager ops = (AppOpsManager) c.getSystemService(Context.APP_OPS_SERVICE);
        return ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.getPackageName())
                == AppOpsManager.MODE_ALLOWED;
    }

    /** Odczytuje listę i przebudowuje widok. */
    void rebuild() {
        view.removeAllViews();
        items.clear();
        if (!hasAccess(act)) {
            noAccess();
            if (onChanged != null) onChanged.run();
            return;
        }
        load();
        if (items.isEmpty()) {
            TextView t = note(act.getString(R.string.recents_empty));
            view.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        } else {
            view.addView(grid(), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        }
        view.addView(bottomBar());
        if (onChanged != null) onChanged.run();
    }

    private void load() {
        UsageStatsManager usm = (UsageStatsManager) act.getSystemService(Context.USAGE_STATS_SERVICE);
        long now = System.currentTimeMillis();
        lastUsed.clear();
        List<UsageStats> st = usm.queryUsageStats(UsageStatsManager.INTERVAL_BEST, now - WINDOW, now);
        if (st != null) for (UsageStats u : st) {
            long t = u.getLastTimeUsed();
            if (t < now - WINDOW || u.getTotalTimeInForeground() <= 0) continue;
            Long old = lastUsed.get(u.getPackageName());
            if (old == null || t > old) lastUsed.put(u.getPackageName(), t);
        }
        String self = act.getPackageName();
        Map<String, MainActivity.AppItem> byPkg = new HashMap<>();
        for (MainActivity.AppItem a : host.apps()) {
            String p = a.cn.getPackageName();
            if (p.equals(self) || !lastUsed.containsKey(p)) continue;
            Long c = closed.get(p);
            if (c != null && lastUsed.get(p) <= c) continue; // zamknięta i od tego czasu nieużywana
            if (!byPkg.containsKey(p)) byPkg.put(p, a);
        }
        items.addAll(byPkg.values());
        items.sort((x, y) -> Long.compare(lastUsed.get(y.cn.getPackageName()), lastUsed.get(x.cn.getPackageName())));
        while (items.size() > MAX) items.remove(items.size() - 1);
    }

    private TextView note(String s) {
        TextView t = new TextView(act);
        t.setText(s);
        t.setTextColor(0xB3FFFFFF);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(24), dp(12), dp(24), dp(12));
        return t;
    }

    private void noAccess() {
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.addView(note(act.getString(R.string.recents_need_access)));
        TextView adb = new TextView(act);
        adb.setText("adb shell appops set " + act.getPackageName() + " GET_USAGE_STATS allow");
        adb.setTextColor(0x80FFFFFF);
        adb.setTypeface(Typeface.MONOSPACE);
        adb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        adb.setGravity(Gravity.CENTER);
        box.addView(adb);
        TextView go = button(act.getString(R.string.recents_grant), accent);
        go.setOnClickListener(v -> {
            try {
                act.startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Exception e) {
                Toast.makeText(act, R.string.settings_unavailable, Toast.LENGTH_SHORT).show();
            }
        });
        LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(56));
        gl.topMargin = dp(18);
        box.addView(go, gl);
        view.addView(box, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
    }

    private TextView button(String text, int color) {
        TextView b = new TextView(act);
        b.setText(text);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(22), 0, dp(22), 0);
        b.setBackground(bg(color, 18));
        return b;
    }

    private View bottomBar() {
        LinearLayout bar = new LinearLayout(act);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0, dp(10), 0, 0);
        TextView info = new TextView(act);
        info.setText(R.string.recents_note);
        info.setTextColor(0x80FFFFFF);
        info.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        bar.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView all = button(act.getString(R.string.close_all), 0xFFC62828);
        all.setOnClickListener(v -> closeAll());
        bar.addView(all, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(52)));
        return bar;
    }

    private View grid() {
        GridView g = new GridView(act);
        int cols = Math.max(3, Math.min(6, (int) (act.getResources().getConfiguration().screenWidthDp * 0.72f / 190)));
        g.setNumColumns(cols);
        g.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        g.setVerticalSpacing(dp(12));
        g.setHorizontalSpacing(dp(12));
        g.setSelector(new ColorDrawable(Color.TRANSPARENT));
        g.setAdapter(new BaseAdapter() {
            public int getCount() { return items.size(); }
            public Object getItem(int p) { return items.get(p); }
            public long getItemId(int p) { return p; }
            public View getView(int p, View cv, ViewGroup parent) { return card(items.get(p)); }
        });
        g.setOnItemClickListener((p, v, pos, id) -> host.launch(items.get(pos)));
        return g;
    }

    private View card(MainActivity.AppItem a) {
        FrameLayout f = new FrameLayout(act);
        LinearLayout c = new LinearLayout(act);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setGravity(Gravity.CENTER_HORIZONTAL);
        c.setPadding(dp(8), dp(16), dp(8), dp(12));
        c.setBackground(bg(0x26FFFFFF, 22));
        ImageView iv = new ImageView(act);
        iv.setImageDrawable(a.icon);
        c.addView(iv, new LinearLayout.LayoutParams(dp(72), dp(72)));
        TextView l = new TextView(act);
        l.setText(a.label);
        l.setTextColor(Color.WHITE);
        l.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        l.setSingleLine(true);
        l.setEllipsize(TextUtils.TruncateAt.END);
        l.setGravity(Gravity.CENTER);
        l.setPadding(0, dp(8), 0, 0);
        c.addView(l, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView when = new TextView(act);
        when.setText(ago(lastUsed.get(a.cn.getPackageName())));
        when.setTextColor(0x99FFFFFF);
        when.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        when.setGravity(Gravity.CENTER);
        c.addView(when, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        f.addView(c, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        ImageView x = new ImageView(act);
        x.setImageResource(R.drawable.ic_close);
        x.setImageTintList(ColorStateList.valueOf(Color.WHITE));
        x.setPadding(dp(9), dp(9), dp(9), dp(9));
        x.setBackground(bg(0xCCC62828, 20));
        x.setContentDescription(act.getString(R.string.close));
        x.setOnClickListener(v -> {
            kill(a.cn.getPackageName());
            Toast.makeText(act, act.getString(R.string.app_closed, a.label), Toast.LENGTH_SHORT).show();
            rebuild();
        });
        FrameLayout.LayoutParams xl = new FrameLayout.LayoutParams(dp(42), dp(42), Gravity.TOP | Gravity.END);
        xl.setMargins(0, dp(6), dp(6), 0);
        f.addView(x, xl);
        return f;
    }

    private String ago(Long t) {
        if (t == null) return "";
        long min = Math.max(0, (System.currentTimeMillis() - t) / 60_000);
        if (min < 1) return act.getString(R.string.ago_now);
        if (min < 60) return act.getString(R.string.ago_min, (int) min);
        return act.getString(R.string.ago_h, (int) (min / 60));
    }

    private void kill(String pkg) {
        ActivityManager am = (ActivityManager) act.getSystemService(Context.ACTIVITY_SERVICE);
        try {
            am.killBackgroundProcesses(pkg);
        } catch (Exception ignored) {
        }
        closed.put(pkg, System.currentTimeMillis());
    }

    private void closeAll() {
        ActivityManager am = (ActivityManager) act.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo before = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(before);
        int n = items.size();
        for (MainActivity.AppItem a : new ArrayList<>(items)) kill(a.cn.getPackageName());
        rebuild();
        // pamięć zwalnia się chwilę po zamknięciu procesów
        ui.postDelayed(() -> {
            ActivityManager.MemoryInfo after = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(after);
            long freed = Math.max(0, after.availMem - before.availMem);
            Toast.makeText(act, act.getString(R.string.closed_all, n, Formatter.formatShortFileSize(act, freed)),
                    Toast.LENGTH_LONG).show();
        }, 1500);
    }
}
