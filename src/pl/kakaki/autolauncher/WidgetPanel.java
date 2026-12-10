package pl.kakaki.autolauncher;

import android.app.Activity;
import android.appwidget.AppWidgetHost;
import android.appwidget.AppWidgetHostView;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.Context;
import android.content.Intent;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.Space;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * Pozioma lista widżetów (np. Home Assistant). Widżety wybiera systemowy
 * selektor (Ustawienia -> AppWidgetPickActivity), który sam nadaje uprawnienie
 * do powiązania — launcher nie potrzebuje żadnych dodatkowych uprawnień.
 */
class WidgetPanel {
    static final int REQ_PICK = 101;
    static final int REQ_CONFIGURE = 102;
    private static final int HOST_ID = 1024;
    private static final String KEY = "widgets";

    private final Activity act;
    private final SharedPreferences prefs;
    private final AppWidgetHost host;
    private final AppWidgetManager awm;
    final HorizontalScrollView view;
    private final LinearLayout row;
    private int pendingId = -1;
    final HaPanel ha;
    private boolean editing;

    void setEditing(boolean on) {
        if (editing == on) return;
        editing = on;
        rebuild();
    }

    WidgetPanel(Activity act, SharedPreferences prefs) {
        this.act = act;
        this.prefs = prefs;
        this.awm = AppWidgetManager.getInstance(act);
        this.host = new AppWidgetHost(act, HOST_ID) {
            @Override
            protected AppWidgetHostView onCreateView(Context context, int appWidgetId, AppWidgetProviderInfo appWidget) {
                return new ThemedHostView(context);
            }
        };
        view = new HorizontalScrollView(act);
        view.setHorizontalScrollBarEnabled(false);
        view.setFillViewport(true);
        row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        view.addView(row, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));
        ha = new HaPanel(act, prefs, this::rebuild);
        // po zmianie wysokości (obrót, pierwszy pomiar) przebuduj, jeśli zmienia się liczba rzędów
        view.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (b - t != ob - ot && rowsFor(b - t) != builtRows) v.post(this::rebuild);
        });
        setupDrag();
        rebuild();
    }

    void start() {
        ha.start();
        try {
            host.startListening();
        } catch (Exception ignored) {
        }
    }

    void stop() {
        ha.stop();
        try {
            host.stopListening();
        } catch (Exception ignored) {
        }
    }

    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, act.getResources().getDisplayMetrics());
    }

    private GradientDrawable card(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(22));
        return g;
    }

    // ------------------------------------------------------------ zapis

    private List<Integer> ids() {
        List<Integer> out = new ArrayList<>();
        String s = prefs.getString(KEY, "");
        for (String p : s.split(",")) {
            if (p.isEmpty()) continue;
            try {
                out.add(Integer.parseInt(p));
            } catch (NumberFormatException ignored) {
            }
        }
        return out;
    }

    private void save(List<Integer> ids) {
        prefs.edit().putString(KEY, TextUtils.join(",", ids)).apply();
    }

    // ------------------------------------------------------------ widok

    /**
     * Wspólna kolejność przycisków HA ("ha:<encja>") i widżetów Androida ("w:<id>").
     * Nowe elementy trafiają na koniec; w edycji przestawia się je strzałkami.
     */
    private List<String> order() {
        List<String> keys = new ArrayList<>();
        for (HaPanel.Tile t : ha.tiles()) keys.add("ha:" + t.entity);
        for (int id : ids()) if (id > 0 && awm.getAppWidgetInfo(id) != null) keys.add("w:" + id);
        List<String> out = new ArrayList<>();
        for (String k : widgetOrder().split("\\|")) if (keys.contains(k) && !out.contains(k)) out.add(k);
        for (String k : keys) if (!out.contains(k)) out.add(k);
        return out;
    }

    private String dragKey;
    /** Kolejność widżetów — osobny klucz; wcześniej dzieliła klucz "order" z siatką aplikacji. */
    private static final String KEY_ORDER = "w_order";

    private String widgetOrder() {
        String o = prefs.getString(KEY_ORDER, null);
        if (o != null) return o;
        String old = prefs.getString("order", "");
        return old.contains("ha:") || old.contains("w:") ? old : "";
    }

    /** Przenosi element na miejsce innego (przeciąganie w trybie edycji). */
    private void moveTo(String key, String target) {
        List<String> o = order();
        int j = o.indexOf(target);
        if (!o.remove(key) || j < 0) return;
        o.add(j, key);
        prefs.edit().putString(KEY_ORDER, TextUtils.join("|", o)).apply();
        rebuild();
    }

    /** Klucz kafelka pod punktem (współrzędne w grupie g); przeszukuje kolumny i rzędy. */
    private static String keyAt(ViewGroup g, float x, float y) {
        for (int i = 0; i < g.getChildCount(); i++) {
            View c = g.getChildAt(i);
            if (x < c.getLeft() || x > c.getRight() || y < c.getTop() || y > c.getBottom()) continue;
            if (c.getTag() instanceof String) return (String) c.getTag();
            if (c instanceof ViewGroup) {
                String k = keyAt((ViewGroup) c, x - c.getLeft(), y - c.getTop());
                if (k != null) return k;
            }
        }
        return null;
    }

    /**
     * Liczba rzędów kafelków zależna od wysokości panelu: na boksie samochodowym (ok. 370 dp) jeden,
     * na wysokim ekranie tabletu dwa albo trzy — żeby kafelki nie były rozciągnięte na cały ekran.
     */
    private int rowsFor(int heightPx) {
        float hDp = heightPx / act.getResources().getDisplayMetrics().density;
        return hDp >= 600 ? 3 : hDp >= 440 ? 2 : 1;
    }

    private int builtRows = 1;

    private void setupDrag() {
        row.setOnDragListener((v, e) -> {
            switch (e.getAction()) {
                case android.view.DragEvent.ACTION_DRAG_STARTED:
                    return dragKey != null;
                case android.view.DragEvent.ACTION_DRAG_LOCATION: {
                    float vx = e.getX() - view.getScrollX();
                    if (vx > view.getWidth() - dp(80)) view.smoothScrollBy(dp(30), 0);
                    else if (vx < dp(80)) view.smoothScrollBy(-dp(30), 0);
                    String t = keyAt(row, e.getX(), e.getY());
                    if (t != null && dragKey != null && !t.equals(dragKey)) moveTo(dragKey, t);
                    return true;
                }
                case android.view.DragEvent.ACTION_DRAG_ENDED:
                    dragKey = null;
                    rebuild();
                    return true;
                default:
                    return true;
            }
        });
    }

    /** Klucze elementów w rozmiarze średnim (pół wysokości, dwa jeden pod drugim). */
    private java.util.Set<String> mediums() {
        java.util.Set<String> out = new java.util.HashSet<>();
        for (String k : prefs.getString("medium", "").split("\\|")) if (!k.isEmpty()) out.add(k);
        return out;
    }

    private void toggleSize(String key) {
        java.util.Set<String> m = mediums();
        if (!m.remove(key)) m.add(key);
        prefs.edit().putString("medium", TextUtils.join("|", m)).apply();
        rebuild();
    }

    void rebuild() {
        row.removeAllViews();
        List<View> units = new ArrayList<>(); // kafelki i kolumny średnich, po kolei
        builtRows = rowsFor(view.getHeight());
        ha.tight = builtRows > 1;
        ha.clearViews();
        java.util.Map<String, HaPanel.Tile> tiles = new java.util.HashMap<>();
        for (HaPanel.Tile t : ha.tiles()) tiles.put("ha:" + t.entity, t);
        java.util.Set<String> med = mediums();
        List<String> o = order();
        LinearLayout column = null; // otwarta kolumna na średnie elementy
        for (int i = 0; i < o.size(); i++) {
            String k = o.get(i);
            boolean m = med.contains(k);
            View v;
            if (k.startsWith("ha:")) {
                v = ha.tileView(tiles.get(k), editing, m);
            } else {
                int id = Integer.parseInt(k.substring(2));
                v = widgetCard(id, awm.getAppWidgetInfo(id));
            }
            v.setTag(k);
            if (k.equals(dragKey)) v.setAlpha(0.2f);
            if (editing) addMoveBar((FrameLayout) v, k, m);
            if (!m) {
                column = null;
                units.add(v);
                continue;
            }
            int w = v.getLayoutParams() != null ? v.getLayoutParams().width : dp(200);
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
            if (column == null) {
                column = new LinearLayout(act);
                column.setOrientation(LinearLayout.VERTICAL);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, ViewGroup.LayoutParams.MATCH_PARENT);
                lp.rightMargin = dp(12);
                column.setLayoutParams(lp);
                units.add(column);
                column.addView(v, cl);
                // pusta połówka, dopóki nie dojdzie drugi średni element
                Space sp = new Space(act);
                column.addView(sp, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            } else {
                column.removeViewAt(1);
                ((LinearLayout.LayoutParams) column.getChildAt(0).getLayoutParams()).bottomMargin = dp(12);
                LinearLayout.LayoutParams clp = (LinearLayout.LayoutParams) column.getLayoutParams();
                clp.width = Math.max(clp.width, w);
                column.addView(v, cl);
                column = null;
            }
        }
        if (editing) {
            units.add(ha.addTileCard());
            units.add(addCard());
        }
        place(units);
    }

    /** Układa elementy w jednym rzędzie albo w kolumnach po kilka rzędów (wysokie ekrany). */
    private void place(List<View> units) {
        int rows = builtRows;
        if (rows <= 1) {
            for (View u : units) row.addView(u);
            return;
        }
        LinearLayout stack = null;
        int n = 0;
        for (View u : units) {
            int w = u.getLayoutParams() != null ? u.getLayoutParams().width : dp(200);
            if (stack == null || n == rows) {
                if (stack != null) fill(stack, rows - n);
                stack = new LinearLayout(act);
                stack.setOrientation(LinearLayout.VERTICAL);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, ViewGroup.LayoutParams.MATCH_PARENT);
                lp.rightMargin = dp(12);
                row.addView(stack, lp);
                n = 0;
            }
            LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
            if (n > 0) sl.topMargin = dp(12);
            stack.addView(u, sl);
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) stack.getLayoutParams();
            lp.width = Math.max(lp.width, w);
            n++;
        }
        if (stack != null) fill(stack, rows - n);
    }

    /** Puste miejsca w ostatniej kolumnie, żeby kafelki miały tę samą wysokość co w pozostałych. */
    private void fill(LinearLayout stack, int empty) {
        for (int i = 0; i < empty; i++) {
            LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
            sl.topMargin = dp(12);
            stack.addView(new Space(act), sl);
        }
    }

    /** Pasek edycji kafelka: uchwyt do przeciągania i zmiana rozmiaru. */
    private void addMoveBar(FrameLayout f, String key, boolean medium) {
        LinearLayout bar = new LinearLayout(act);
        bar.setGravity(Gravity.CENTER);
        int h = dp(medium ? 36 : 44);

        android.widget.ImageView grip = new android.widget.ImageView(act);
        grip.setImageResource(R.drawable.ic_drag);
        grip.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        grip.setPadding(dp(8), dp(medium ? 6 : 9), dp(8), dp(medium ? 6 : 9));
        grip.setBackground(card(0x99000000));
        grip.setContentDescription(act.getString(R.string.drag));
        grip.setOnTouchListener((v, e) -> {
            if (e.getActionMasked() != android.view.MotionEvent.ACTION_DOWN) return true;
            dragKey = key;
            f.startDragAndDrop(android.content.ClipData.newPlainText("tile", key), new View.DragShadowBuilder(f), null, 0);
            f.setAlpha(0.2f);
            return true;
        });
        LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(dp(56), h);
        gl.leftMargin = gl.rightMargin = dp(4);
        bar.addView(grip, gl);

        // rozmiar: ikona pokazuje, na jaki układ się przełączy
        android.widget.ImageView sz = new android.widget.ImageView(act);
        sz.setImageResource(medium ? R.drawable.ic_size_large : R.drawable.ic_size_medium);
        sz.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        sz.setPadding(dp(8), dp(medium ? 6 : 9), dp(8), dp(medium ? 6 : 9));
        sz.setBackground(card(0xCC1E5A8C));
        sz.setContentDescription(act.getString(medium ? R.string.size_large : R.string.size_medium));
        sz.setOnClickListener(v -> toggleSize(key));
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(dp(56), h);
        sl.leftMargin = sl.rightMargin = dp(4);
        bar.addView(sz, sl);

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        lp.bottomMargin = dp(medium ? 6 : 12);
        f.addView(bar, lp);
    }

    private int cardWidth(AppWidgetProviderInfo info) {
        // szerokość z minimalnych wymiarów widżetu, w rozsądnych granicach
        int min = info.minWidth > 0 ? info.minWidth : dp(250);
        return Math.max(dp(260), Math.min(dp(520), min + dp(40)));
    }

    private View widgetCard(int id, AppWidgetProviderInfo info) {
        FrameLayout f = new FrameLayout(act);
        f.setBackground(card(0x1FFFFFFF));
        f.setPadding(dp(8), dp(8), dp(8), dp(8));
        f.setClipToOutline(true);
        int w = cardWidth(info);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, ViewGroup.LayoutParams.MATCH_PARENT);
        lp.rightMargin = dp(12);
        f.setLayoutParams(lp);

        AppWidgetHostView hv = host.createView(widgetContext(info), id, info);
        f.addView(hv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        f.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l == or - ol && b - t == ob - ot) return;
            float d = act.getResources().getDisplayMetrics().density;
            int wd = (int) ((r - l - dp(16)) / d), hd = (int) ((b - t - dp(16)) / d);
            try {
                hv.updateAppWidgetSize(new Bundle(), wd, hd, wd, hd);
            } catch (Exception ignored) {
            }
        });

        TextView x = new TextView(act);
        x.setText("✕");
        x.setTextColor(0xCCFFFFFF);
        x.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        x.setGravity(Gravity.CENTER);
        x.setBackground(card(0x66000000));
        x.setOnClickListener(v -> remove(id));
        x.setVisibility(editing ? View.VISIBLE : View.GONE);
        FrameLayout.LayoutParams xl = new FrameLayout.LayoutParams(dp(28), dp(28), Gravity.TOP | Gravity.END);
        f.addView(x, xl);
        return f;
    }

    /**
     * Kontekst z motywem aplikacji, która dostarcza widżet. Część widżetów
     * (np. Home Assistant) używa w układzie atrybutów ze swojego motywu
     * (?attr/...), których motyw launchera nie zna — bez tego rysowanie się wywraca.
     */
    private Context widgetContext(AppWidgetProviderInfo info) {
        try {
            String pkg = info.provider.getPackageName();
            Context pc = act.createPackageContext(pkg, Context.CONTEXT_IGNORE_SECURITY);
            int theme = act.getPackageManager().getApplicationInfo(pkg, 0).theme;
            ContextThemeWrapper ctx = new ContextThemeWrapper(pc, theme != 0 ? theme : android.R.style.Theme_DeviceDefault);
            // Motyw specjalnie dla widżetów, np. Theme.HomeAssistant -> Theme.HomeAssistant.Widget
            if (theme != 0) {
                try {
                    String name = pc.getResources().getResourceEntryName(theme);
                    int w = pc.getResources().getIdentifier(name + ".Widget", "style", pkg);
                    if (w == 0) w = pc.getResources().getIdentifier(name.replace('.', '_') + "_Widget", "style", pkg);
                    if (w != 0) ctx.getTheme().applyStyle(w, true);
                } catch (Exception ignored) {
                }
            }
            return ctx;
        } catch (Exception e) {
            return act.getApplicationContext();
        }
    }

    /** Widok startowy widżetu rysowany z motywem dostarczonym przez launcher (widgetContext). */
    static class ThemedHostView extends AppWidgetHostView {
        ThemedHostView(Context themed) {
            super(themed);
        }

        @Override
        protected View getDefaultView() {
            AppWidgetProviderInfo info = getAppWidgetInfo();
            if (info != null && info.initialLayout != 0) {
                try {
                    Context c = getContext();
                    return LayoutInflater.from(c).cloneInContext(c).inflate(info.initialLayout, this, false);
                } catch (Exception ignored) {
                }
            }
            return super.getDefaultView();
        }
    }

    private View addCard() {
        TextView t = new TextView(act);
        t.setText(R.string.add_android_widget);
        t.setTextColor(0xB3FFFFFF);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        t.setGravity(Gravity.CENTER);
        GradientDrawable g = card(0x14FFFFFF);
        g.setStroke(dp(2), 0x33FFFFFF, dp(8), dp(6));
        t.setBackground(g);
        t.setOnClickListener(v -> pick());
        t.setLayoutParams(new LinearLayout.LayoutParams(dp(200), ViewGroup.LayoutParams.MATCH_PARENT));
        return t;
    }

    // ------------------------------------------------------------ dodawanie / usuwanie

    private void pick() {
        pendingId = host.allocateAppWidgetId();
        Intent i = new Intent(AppWidgetManager.ACTION_APPWIDGET_PICK);
        i.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, pendingId);
        i.putParcelableArrayListExtra(AppWidgetManager.EXTRA_CUSTOM_INFO, new ArrayList<>());
        i.putParcelableArrayListExtra(AppWidgetManager.EXTRA_CUSTOM_EXTRAS, new ArrayList<>());
        try {
            act.startActivityForResult(i, REQ_PICK);
        } catch (Exception e) {
            host.deleteAppWidgetId(pendingId);
            pendingId = -1;
            Toast.makeText(act, R.string.no_widget_picker, Toast.LENGTH_SHORT).show();
        }
    }

    /** @return true, jeśli wynik dotyczył widżetów */
    boolean onResult(int req, int res, Intent data) {
        if (req != REQ_PICK && req != REQ_CONFIGURE) return false;
        int id = data != null ? data.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, pendingId) : pendingId;
        if (res != Activity.RESULT_OK || id == -1) {
            if (id != -1) host.deleteAppWidgetId(id);
            pendingId = -1;
            return true;
        }
        AppWidgetProviderInfo info = awm.getAppWidgetInfo(id);
        if (info == null) {
            host.deleteAppWidgetId(id);
            pendingId = -1;
            return true;
        }
        if (req == REQ_PICK && info.configure != null) {
            pendingId = id;
            try {
                host.startAppWidgetConfigureActivityForResult(act, id, 0, REQ_CONFIGURE, null);
                return true;
            } catch (Exception e) {
                // nie da się skonfigurować — dodaj bez konfiguracji
            }
        }
        List<Integer> list = ids();
        if (!list.contains(id)) list.add(id);
        save(list);
        pendingId = -1;
        rebuild();
        return true;
    }

    private void remove(int id) {
        List<Integer> list = ids();
        list.remove(Integer.valueOf(id));
        save(list);
        host.deleteAppWidgetId(id);
        rebuild();
    }
}
