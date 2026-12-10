package pl.kakaki.autolauncher;

import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * Tryb jazdy: do czterech dużych przycisków (kafelki Home Assistant albo aplikacje),
 * łatwych do trafienia bez celowania. Ustawia się je w trybie edycji.
 */
class DrivePanel {
    interface Host {
        MainActivity.AppItem app(String key);

        List<MainActivity.AppItem> apps();

        void launch(MainActivity.AppItem a);
    }

    static final int MAX = 4;
    private static final String KEY = "drive";
    private final MainActivity act;
    private final SharedPreferences prefs;
    private final HaPanel ha;
    private final Host host;
    final LinearLayout view;

    DrivePanel(MainActivity act, SharedPreferences prefs, HaPanel ha, Host host) {
        this.act = act;
        this.prefs = prefs;
        this.ha = ha;
        this.host = host;
        view = new LinearLayout(act);
        view.setOrientation(LinearLayout.VERTICAL);
    }

    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, act.getResources().getDisplayMetrics());
    }

    private GradientDrawable card(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(26));
        return g;
    }

    /** Zapisane elementy, bez tych, których już nie ma (odinstalowana aplikacja, usunięty kafelek). */
    private List<String> items() {
        List<String> out = new ArrayList<>();
        List<String> haKeys = new ArrayList<>();
        for (HaPanel.Tile t : ha.tiles()) haKeys.add(t.entity);
        for (String k : prefs.getString(KEY, "").split("\\|")) {
            if (k.isEmpty() || out.contains(k)) continue;
            if (k.startsWith("ha:") ? haKeys.contains(k.substring(3)) : host.app(k.substring(4)) != null) out.add(k);
        }
        return out.size() > MAX ? out.subList(0, MAX) : out;
    }

    private void save(List<String> l) {
        prefs.edit().putString(KEY, TextUtils.join("|", l)).apply();
    }

    void rebuild(boolean editing) {
        view.removeAllViews();
        ha.clearViews();
        List<View> cells = new ArrayList<>();
        List<String> its = items();
        int count = its.size() + (editing && its.size() < MAX ? 1 : 0);
        boolean twoRows = count > 2; // przy dwóch rzędach mniejsze ikony, żeby zmieściła się podpowiedź
        for (String k : its) cells.add(cell(k, editing, twoRows));
        if (editing && cells.size() < MAX) cells.add(addCard());
        if (cells.isEmpty()) {
            TextView t = new TextView(act);
            t.setText(R.string.drive_empty);
            t.setTextColor(0xB3FFFFFF);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
            t.setGravity(Gravity.CENTER);
            view.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            return;
        }
        int perRow = cells.size() <= 2 ? cells.size() : 2;
        LinearLayout row = null;
        for (int i = 0; i < cells.size(); i++) {
            if (i % perRow == 0) {
                row = new LinearLayout(act);
                LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
                if (i > 0) rl.topMargin = dp(14);
                view.addView(row, rl);
            }
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            if (i % perRow > 0) cl.leftMargin = dp(14);
            row.addView(cells.get(i), cl);
        }
    }

    private View cell(String key, boolean editing, boolean small) {
        View content;
        if (key.startsWith("ha:")) {
            HaPanel.Tile tile = null;
            for (HaPanel.Tile t : ha.tiles()) if (t.entity.equals(key.substring(3))) tile = t;
            content = ha.tileView(tile, false, small);
        } else {
            MainActivity.AppItem a = host.app(key.substring(4));
            LinearLayout c = new LinearLayout(act);
            c.setOrientation(LinearLayout.VERTICAL);
            c.setGravity(Gravity.CENTER);
            c.setBackground(card(0x1FFFFFFF));
            ImageView iv = new ImageView(act);
            iv.setImageDrawable(a.icon);
            c.addView(iv, new LinearLayout.LayoutParams(dp(small ? 72 : 110), dp(small ? 72 : 110)));
            TextView l = new TextView(act);
            l.setText(a.label);
            l.setTextColor(Color.WHITE);
            l.setTextSize(TypedValue.COMPLEX_UNIT_SP, small ? 22 : 28);
            l.setSingleLine(true);
            l.setEllipsize(TextUtils.TruncateAt.END);
            l.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ll.topMargin = dp(small ? 6 : 14);
            c.addView(l, ll);
            c.setOnClickListener(v -> host.launch(a));
            content = c;
        }
        content.setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout f = new FrameLayout(act);
        f.addView(content);
        if (editing) {
            // w edycji przycisk nic nie przełącza: zakryty przezroczystą warstwą, w rogu ✕
            View shield = new View(act);
            shield.setClickable(true);
            f.addView(shield, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            TextView x = new TextView(act);
            x.setText("✕");
            x.setTextColor(Color.WHITE);
            x.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
            x.setGravity(Gravity.CENTER);
            x.setBackground(card(0x99B3261E));
            x.setOnClickListener(v -> {
                List<String> l = items();
                l.remove(key);
                save(new ArrayList<>(l));
                rebuild(true);
            });
            FrameLayout.LayoutParams xl = new FrameLayout.LayoutParams(dp(44), dp(44), Gravity.TOP | Gravity.END);
            xl.topMargin = xl.rightMargin = dp(10);
            f.addView(x, xl);
        }
        return f;
    }

    private View addCard() {
        TextView t = new TextView(act);
        t.setText(R.string.drive_add);
        t.setTextColor(0xB3FFFFFF);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        t.setGravity(Gravity.CENTER);
        GradientDrawable g = card(0x14FFFFFF);
        g.setStroke(dp(2), 0x33FFFFFF, dp(8), dp(6));
        t.setBackground(g);
        t.setOnClickListener(v -> pick());
        return t;
    }

    /** Wybór: najpierw kafelki Home Assistant, potem aplikacje. */
    private void pick() {
        List<String> keys = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        List<String> have = items();
        for (HaPanel.Tile t : ha.tiles()) {
            if (have.contains("ha:" + t.entity)) continue;
            keys.add("ha:" + t.entity);
            labels.add("⌂  " + t.label);
        }
        for (MainActivity.AppItem a : host.apps()) {
            String k = "app:" + a.key();
            if (have.contains(k)) continue;
            keys.add(k);
            labels.add(a.label.toString());
        }
        new AlertDialog.Builder(act, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(R.string.drive_pick)
                .setItems(labels.toArray(new String[0]), (d, w) -> {
                    List<String> l = new ArrayList<>(items());
                    l.add(keys.get(w));
                    save(l);
                    rebuild(true);
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }
}
