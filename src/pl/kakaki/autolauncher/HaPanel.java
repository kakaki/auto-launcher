package pl.kakaki.autolauncher;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Kafelki Home Assistant: stan na żywo i przełączanie przez REST API HA
 * (najpierw sieć domowa, potem Nabu Casa). Token wpisuje użytkownik w trybie edycji.
 * Widżety z aplikacji HA nie działają na tym boksie — AWBMS blokuje im broadcasty.
 */
class HaPanel {
    // Adresy, token i webhooki ustawia się na ekranie (okno „Połączenie HA”), nic nie jest wpisane w kod.
    private static final String KEY_LOCAL = "ha_local";
    private static final String KEY_REMOTE = "ha_remote";
    private static final String KEY_HOOK_LOCAL = "ha_hook_local";
    private static final String KEY_HOOK_CLOUD = "ha_hook_cloud";

    private static final String KEY_TOKEN = "ha_token";
    private static final String KEY_TILES = "ha_tiles";
    private static final int TILE_BG = 0x1FFFFFFF;
    private static final String[] DOMAINS = {"cover", "light", "switch", "lock", "fan", "input_boolean",
            "script", "scene", "button", "input_button", "automation", "sensor", "binary_sensor", "camera"};
    /** Kafelki tylko do odczytu: pokazują stan, nic nie przełączają. */
    private static boolean readOnly(String entity) {
        return entity.startsWith("sensor.") || entity.startsWith("binary_sensor.") || entity.startsWith("camera.")
                || entity.startsWith("weather.");
    }

    private static boolean isCamera(String entity) {
        return entity.startsWith("camera.");
    }

    /** Ostatnie klatki kamer (camera_proxy), odświeżane co drugi cykl. */
    private final Map<String, android.graphics.Bitmap> cams = new HashMap<>();
    private int pollCount;

    private final Activity act;
    private final SharedPreferences prefs;
    private final Runnable onChanged;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Map<String, JSONObject> states = new HashMap<>();
    private final Map<String, Runnable> refreshers = new HashMap<>();
    /** która baza ostatnio działała: 0 = dom, 1 = Nabu Casa */
    private volatile int preferred = 0;
    private boolean polling;

    HaPanel(Activity act, SharedPreferences prefs, Runnable onChanged) {
        this.act = act;
        this.prefs = prefs;
        this.onChanged = onChanged;
    }

    // ------------------------------------------------------------ konfiguracja

    /** Hold time (s) for gates and locks; older configs stored 3. */
    static final int HOLD_S = 2;

    static class Tile {
        String entity, label;
        int hold;

        Tile(String entity, String label, int hold) {
            this.entity = entity;
            this.label = label;
            this.hold = hold;
        }
    }

    /**
     * Tryb demo do zrzutów ekranu (adb: am start ... --ez demo true): przykładowe kafelki
     * i stany, bez łączenia z Home Assistant. Nie zapisuje się — znika po restarcie.
     */
    static boolean demo;

    private static final String[][] DEMO = {
            {"cover.brama", "demo_gate", "3", "closed"},
            {"cover.garaz", "demo_garage", "3", "open"},
            {"light.salon", "demo_living", "0", "on"},
            {"light.taras", "demo_terrace", "0", "off"},
            {"lock.furtka", "demo_wicket", "3", "locked"},
    };

    List<Tile> tiles() {
        List<Tile> out = new ArrayList<>();
        if (demo) {
            for (String[] d : DEMO) out.add(new Tile(d[0], act.getString(act.getResources().getIdentifier(d[1], "string", act.getPackageName())), Integer.parseInt(d[2]) > 0 ? HOLD_S : 0));
            return out;
        }
        String raw = prefs.getString(KEY_TILES, null);
        if (raw == null) return out; // pierwsze uruchomienie: bez kafelków, dodaje się je w edycji
        try {
            JSONArray a = new JSONArray(raw);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                out.add(new Tile(o.getString("e"), o.optString("n", o.getString("e")), o.optInt("h", 0) > 0 ? HOLD_S : 0));
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private void save(List<Tile> list) {
        JSONArray a = new JSONArray();
        try {
            for (Tile t : list) a.put(new JSONObject().put("e", t.entity).put("n", t.label).put("h", t.hold));
        } catch (Exception ignored) {
        }
        prefs.edit().putString(KEY_TILES, a.toString()).apply();
    }

    private String token() {
        return prefs.getString(KEY_TOKEN, "");
    }

    private String pref(String key) {
        String v = prefs.getString(key, "").trim();
        while (v.endsWith("/")) v = v.substring(0, v.length() - 1);
        return v;
    }

    /** Czy jest token i choć jeden adres HA. */
    boolean configured() {
        if (demo) return true;
        return hasToken() && !(pref(KEY_LOCAL).isEmpty() && pref(KEY_REMOTE).isEmpty());
    }

    boolean hasToken() {
        return !token().isEmpty();
    }

    // ------------------------------------------------------------ HTTP

    private String request(String method, String path, String body) throws Exception {
        return new String(requestBytes(method, path, body), "UTF-8");
    }

    private byte[] requestBytes(String method, String path, String body) throws Exception {
        return requestBytes(method, path, body, 1200, 8000);
    }

    /** Jak wyżej, z własnymi limitami czasu (np. rozmowa z Assist trwa dłużej). */
    private byte[] requestBytes(String method, String path, String body, int localTimeout, int remoteTimeout) throws Exception {
        String local = pref(KEY_LOCAL), remote = pref(KEY_REMOTE);
        String[] bases = preferred == 0 ? new String[]{local, remote} : new String[]{remote, local};
        Exception last = new Exception(act.getString(R.string.ha_no_address));
        for (String base : bases) {
            if (base.isEmpty()) continue;
            try {
                byte[] r = httpBytes(method, base + path, body, base.equals(local) ? localTimeout : remoteTimeout, true);
                preferred = base.equals(local) ? 0 : 1;
                return r;
            } catch (SecurityException e) {
                throw e; // zły token — nie ma sensu próbować drugiej drogi
            } catch (Exception e) {
                last = e;
            }
        }
        throw last;
    }

    private String http(String method, String url, String body, int timeout, boolean auth) throws Exception {
        return new String(httpBytes(method, url, body, timeout, auth), "UTF-8");
    }

    private byte[] httpBytes(String method, String url, String body, int timeout, boolean auth) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(timeout);
            c.setReadTimeout(Math.max(timeout, 5000));
            c.setRequestMethod(method);
            if (auth) c.setRequestProperty("Authorization", "Bearer " + token());
            c.setRequestProperty("Content-Type", "application/json");
            if (body != null) {
                c.setDoOutput(true);
                c.getOutputStream().write(body.getBytes("UTF-8"));
            }
            int code = c.getResponseCode();
            if (code == 401 || code == 403) throw new SecurityException("token");
            if (code < 200 || code >= 300) throw new Exception("HTTP " + code);
            InputStream in = c.getInputStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return bo.toByteArray();
        } finally {
            c.disconnect();
        }
    }

    private boolean webhook(String entity) {
        String body = "{\"entity_id\":\"" + entity + "\"}";
        String[] urls = {pref(KEY_HOOK_LOCAL), pref(KEY_HOOK_CLOUD)};
        for (int i = 0; i < urls.length; i++) {
            String url = urls[i];
            if (url.isEmpty()) continue;
            try {
                http("POST", url, body, i == 0 ? 1200 : 8000, false);
                return true;
            } catch (Exception ignored) {
            }
        }
        return false;
    }

    /** Przełącza encję; zwraca null przy sukcesie albo komunikat błędu. */
    private String toggle(String entity) {
        if (demo) {
            try {
                JSONObject s = states.get(entity);
                String st = s == null ? "off" : s.optString("state");
                String next = st.equals("on") ? "off" : st.equals("off") ? "on"
                        : st.equals("open") ? "closed" : st.equals("closed") ? "open"
                        : st.equals("locked") ? "unlocked" : "locked";
                states.put(entity, new JSONObject().put("state", next));
            } catch (Exception ignored) {
            }
            return null;
        }
        if (!hasToken()) return webhook(entity) ? null : act.getString(R.string.ha_offline);
        String domain = entity.substring(0, entity.indexOf('.'));
        String service;
        switch (domain) {
            case "cover": service = "cover/toggle"; break;
            case "lock":
                JSONObject s = states.get(entity);
                service = s != null && "locked".equals(s.optString("state")) ? "lock/unlock" : "lock/lock";
                break;
            case "script": service = "script/turn_on"; break;
            case "scene": service = "scene/turn_on"; break;
            case "button": service = "button/press"; break;
            case "input_button": service = "input_button/press"; break;
            case "automation": service = "automation/trigger"; break;
            default: service = "homeassistant/toggle";
        }
        try {
            request("POST", "/api/services/" + service, "{\"entity_id\":\"" + entity + "\"}");
            return null;
        } catch (SecurityException e) {
            return act.getString(R.string.ha_bad_token);
        } catch (Exception e) {
            return act.getString(R.string.ha_offline);
        }
    }

    // ------------------------------------------------------------ odświeżanie stanu

    void start() {
        if (polling) return;
        polling = true;
        ui.post(poll);
    }

    void stop() {
        polling = false;
        ui.removeCallbacks(poll);
    }

    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            if (!polling) return;
            refreshNow();
            ui.postDelayed(this, 5000);
        }
    };

    private void refreshNow() {
        if (demo) {
            for (String[] d : DEMO) {
                if (states.containsKey(d[0])) continue;
                try {
                    states.put(d[0], new JSONObject().put("state", d[3]));
                } catch (Exception ignored) {
                }
            }
            for (Runnable r : refreshers.values()) r.run();
            return;
        }
        if (!configured()) return;
        List<Tile> list = tiles();
        if (list.isEmpty()) return;
        new Thread(() -> {
            Map<String, JSONObject> got = new HashMap<>();
            Map<String, android.graphics.Bitmap> pics = new HashMap<>();
            boolean camTurn = pollCount++ % 2 == 0;
            for (Tile t : list) {
                try {
                    got.put(t.entity, new JSONObject(request("GET", "/api/states/" + t.entity, null)));
                } catch (Exception ignored) {
                }
                if (isCamera(t.entity) && camTurn && refreshers.containsKey(t.entity)) {
                    android.graphics.Bitmap b = snapshot(t.entity, 640);
                    if (b != null) pics.put(t.entity, b);
                }
            }
            ui.post(() -> {
                states.putAll(got);
                cams.putAll(pics);
                for (Runnable r : refreshers.values()) r.run();
            });
        }).start();
    }

    // ------------------------------------------------------------ widok kafelka

    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, act.getResources().getDisplayMetrics());
    }

    private GradientDrawable card(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(22));
        return g;
    }

    private static int iconFor(String entity, String label, JSONObject st) {
        String dc = st != null ? st.optJSONObject("attributes") != null
                ? st.optJSONObject("attributes").optString("device_class", "") : "" : "";
        String n = (entity + " " + label).toLowerCase(Locale.ROOT);
        if ("garage".equals(dc) || n.contains("gara")) return R.drawable.ic_garage;
        if ("gate".equals(dc) || n.contains("bram") || n.contains("furt")) return R.drawable.ic_gate;
        if (entity.startsWith("light.")) return R.drawable.ic_bulb;
        if (entity.startsWith("sensor.") || entity.startsWith("binary_sensor.") || entity.startsWith("weather."))
            return R.drawable.ic_sensor;
        if (entity.startsWith("camera.")) return R.drawable.ic_camera;
        if (entity.startsWith("script.") || entity.startsWith("scene.") || entity.startsWith("automation.")
                || entity.startsWith("button.") || entity.startsWith("input_button.")) return R.drawable.ic_play;
        if (entity.startsWith("cover.")) return R.drawable.ic_gate;
        return R.drawable.ic_power;
    }

    private String stateText(String entity, JSONObject st) {
        if (st == null) return "";
        String s = st.optString("state");
        JSONObject at = st.optJSONObject("attributes");
        if (entity.startsWith("sensor.") && !"unavailable".equals(s) && !"unknown".equals(s)) {
            String unit = at != null ? at.optString("unit_of_measurement", "") : "";
            try { // zaokrąglij długie ułamki
                double d = Double.parseDouble(s);
                if (s.contains(".") && s.length() - s.indexOf('.') > 2) s = String.format(Locale.getDefault(), "%.1f", d);
            } catch (NumberFormatException ignored) {
            }
            return unit.isEmpty() ? s : s + " " + unit;
        }
        if (entity.startsWith("binary_sensor.")) {
            String dc = at != null ? at.optString("device_class", "") : "";
            boolean door = dc.equals("door") || dc.equals("window") || dc.equals("garage_door") || dc.equals("opening");
            if (door && s.equals("on")) return act.getString(R.string.st_open);
            if (door && s.equals("off")) return act.getString(R.string.st_closed);
        }
        if (entity.startsWith("camera.")) return "";
        switch (s) {
            case "open": return act.getString(R.string.st_open);
            case "closed": return act.getString(R.string.st_closed);
            case "opening": return act.getString(R.string.st_opening);
            case "closing": return act.getString(R.string.st_closing);
            case "on": return act.getString(R.string.st_on);
            case "off": return act.getString(R.string.st_off);
            case "locked": return act.getString(R.string.st_locked);
            case "unlocked": return act.getString(R.string.st_unlocked);
            case "unavailable": return act.getString(R.string.st_unavailable);
            case "unknown": return act.getString(R.string.st_unknown);
            default: return entity.startsWith("script.") || entity.startsWith("scene.") ? "" : s;
        }
    }

    private static boolean active(JSONObject st) {
        if (st == null) return false;
        String s = st.optString("state");
        return s.equals("open") || s.equals("opening") || s.equals("closing") || s.equals("on") || s.equals("unlocked");
    }

    /** Kafelki są niskie (kilka rzędów na wysokim ekranie) — w edycji średnie chowają ikonę. */
    boolean tight;

    View tileView(Tile tile, boolean editing, boolean compact) {
        FrameLayout frame = new FrameLayout(act);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(200), ViewGroup.LayoutParams.MATCH_PARENT);
        lp.rightMargin = dp(12);
        frame.setLayoutParams(lp);

        ImageView pic = null;
        if (isCamera(tile.entity)) { // podgląd kamery pod napisami
            pic = new ImageView(act);
            pic.setScaleType(ImageView.ScaleType.CENTER_CROP);
            pic.setClipToOutline(true);
            pic.setBackground(card(0xFF000000));
            frame.addView(pic, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        final ImageView camView = pic;
        LinearLayout t = new LinearLayout(act);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setGravity(Gravity.CENTER);
        t.setBackground(card(TILE_BG));
        frame.addView(t, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        ImageView iv = new ImageView(act);
        t.addView(iv, new LinearLayout.LayoutParams(dp(compact ? 44 : 84), dp(compact ? 44 : 84)));

        TextView name = new TextView(act);
        name.setText(tile.label);
        name.setTextColor(Color.WHITE);
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, compact ? 19 : 26);
        name.setGravity(Gravity.CENTER);
        name.setSingleLine(true);
        LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nl.topMargin = dp(compact ? 4 : 12);
        t.addView(name, nl);

        TextView state = new TextView(act);
        state.setTextSize(TypedValue.COMPLEX_UNIT_SP, compact ? 15 : 18);
        state.setGravity(Gravity.CENTER);
        t.addView(state, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        boolean ro = readOnly(tile.entity);
        boolean action = tile.entity.startsWith("script.") || tile.entity.startsWith("scene.")
                || tile.entity.startsWith("button.") || tile.entity.startsWith("input_button.")
                || tile.entity.startsWith("automation.");
        final String idle = editing ? act.getString(R.string.hint_edit)
                : isCamera(tile.entity) ? act.getString(R.string.hint_camera)
                : ro ? ""
                : tile.hold > 0 ? act.getString(R.string.hint_hold, tile.hold)
                : act.getString(action ? R.string.hint_run : R.string.hint_tap);
        TextView hint = new TextView(act);
        hint.setText(idle);
        hint.setTextColor(0x80FFFFFF);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, compact ? 12 : 14);
        hint.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hl.topMargin = dp(compact ? 2 : 8);
        t.addView(hint, hl);
        if (idle.isEmpty()) hint.setVisibility(View.GONE);
        if (editing) {
            // miejsce na pasek edycji (uchwyt + rozmiar) na dole, żeby nie zasłaniał nazwy i stanu;
            // podpowiedź i — w średnich kafelkach — ikona znikają, bo w niskich kafelkach się nie mieszczą
            hint.setVisibility(View.GONE);
            if (compact && tight) iv.setVisibility(View.GONE);
            t.setPadding(0, 0, 0, dp(compact ? 42 : 56));
        }

        final boolean[] busy = {false};
        Runnable paint = () -> {
            JSONObject st = states.get(tile.entity);
            iv.setImageResource(iconFor(tile.entity, tile.label, st));
            boolean on = active(st);
            iv.setColorFilter(on ? 0xFFFFC107 : Color.WHITE);
            state.setText(configured() ? stateText(tile.entity, st) : "");
            state.setTextColor(on ? 0xFFFFC107 : 0xCCFFFFFF);
            android.graphics.Bitmap b = camView != null ? cams.get(tile.entity) : null;
            if (b != null) {
                camView.setImageBitmap(b);
                iv.setVisibility(View.GONE);
            }
            // na obrazie z kamery tylko lekkie przyciemnienie u dołu, żeby nazwa była czytelna
            if (!busy[0]) t.setBackground(b != null ? new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0x00000000, 0x99000000}) {{ setCornerRadius(dp(22)); }}
                    : card(on ? 0x33FFC107 : TILE_BG));
        };
        paint.run();
        refreshers.put(tile.entity, paint);

        if (editing) {
            t.setOnClickListener(v -> editTile(tile));
            TextView x = new TextView(act);
            x.setText("✕");
            x.setTextColor(Color.WHITE);
            x.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            x.setGravity(Gravity.CENTER);
            x.setBackground(card(0x99B3261E));
            x.setOnClickListener(v -> removeTile(tile.entity));
            int xs = compact ? 30 : 36;
            FrameLayout.LayoutParams xl = new FrameLayout.LayoutParams(dp(xs), dp(xs), Gravity.TOP | Gravity.END);
            xl.topMargin = dp(compact ? 4 : 8);
            xl.rightMargin = dp(compact ? 4 : 8);
            frame.addView(x, xl);
            return frame;
        }

        if (ro) {
            t.setOnClickListener(v -> {
                if (isCamera(tile.entity)) showCamera(tile);
                else refreshNow();
            });
            return frame;
        }

        Runnable fire = () -> {
            busy[0] = true;
            t.setBackground(card(0x40FFFFFF));
            hint.setText(R.string.sending);
            new Thread(() -> {
                String err = toggle(tile.entity);
                ui.post(() -> {
                    t.setBackground(card(err == null ? 0xFF1E7D4F : 0xFFB3261E));
                    hint.setText(err == null ? act.getString(R.string.sent) : err);
                    ui.postDelayed(() -> {
                        busy[0] = false;
                        hint.setText(idle);
                        paint.run();
                    }, 2000);
                    ui.postDelayed(this::refreshNow, 1500);
                });
            }).start();
        };

        if (tile.hold <= 0) {
            t.setOnClickListener(v -> { if (!busy[0]) fire.run(); });
            return frame;
        }

        // Przytrzymanie: przypadkowe dotknięcie nic nie robi.
        final long[] start = {0};
        final long holdMs = tile.hold * 1000L;
        Runnable[] tick = new Runnable[1];
        tick[0] = () -> {
            long left = holdMs - (SystemClock.uptimeMillis() - start[0]);
            if (left <= 0) {
                start[0] = 0;
                fire.run();
                return;
            }
            t.setBackground(card(blend(TILE_BG, 0xCC1E7D4F, 1f - left / (float) holdMs)));
            hint.setText(act.getString(R.string.holding, (int) Math.ceil(left / 1000.0)));
            t.postDelayed(tick[0], 50);
        };
        t.setOnTouchListener((v, e) -> {
            if (busy[0]) return true;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    start[0] = SystemClock.uptimeMillis();
                    t.post(tick[0]);
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (start[0] != 0) {
                        start[0] = 0;
                        t.removeCallbacks(tick[0]);
                        hint.setText(idle);
                        paint.run();
                        t.setBackground(card(active(states.get(tile.entity)) ? 0x33FFC107 : TILE_BG));
                    }
                    break;
            }
            return true;
        });
        return frame;
    }

    /** Karta widoczna tylko w trybie edycji: dodanie kafelka HA. */
    View addTileCard() {
        TextView add = dashed(act.getString(R.string.add_ha_button));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(200), ViewGroup.LayoutParams.MATCH_PARENT);
        lp.rightMargin = dp(12);
        add.setLayoutParams(lp);
        add.setOnClickListener(v -> {
            if (!configured()) tokenDialog(this::pickEntity);
            else pickEntity();
        });
        return add;
    }

    /** Okno ustawień połączenia (ikonka HA w nagłówku). */
    void openSettings() {
        tokenDialog(null);
    }

    /** Wywoływane po zmianie ustawień połączenia (np. odświeżenie ikonki w nagłówku). */
    Runnable onConfigChanged;

    private void configChanged() {
        onChanged.run();
        if (onConfigChanged != null) onConfigChanged.run();
    }

    private TextView dashed(String text) {
        TextView t = new TextView(act);
        t.setText(text);
        t.setTextColor(0xB3FFFFFF);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        t.setGravity(Gravity.CENTER);
        GradientDrawable g = card(0x14FFFFFF);
        g.setStroke(dp(2), 0x33FFFFFF, dp(8), dp(6));
        t.setBackground(g);
        return t;
    }

    // ------------------------------------------------------------ dialogi

    private AlertDialog.Builder dialog() {
        return new AlertDialog.Builder(act, android.R.style.Theme_DeviceDefault_Dialog_Alert);
    }

    private EditText field(LinearLayout box, String label, String key, String hint, boolean secret) {
        TextView l = new TextView(act);
        l.setText(label);
        l.setTextColor(0xCCFFFFFF);
        l.setPadding(0, dp(10), 0, 0);
        box.addView(l);
        EditText e = new EditText(act);
        e.setHint(hint);
        e.setSingleLine(true);
        e.setText(prefs.getString(key, ""));
        e.setInputType(InputType.TYPE_CLASS_TEXT | (secret
                ? InputType.TYPE_TEXT_VARIATION_PASSWORD : InputType.TYPE_TEXT_VARIATION_URI));
        box.addView(e);
        return e;
    }

    /** Okno „Połączenie HA”: adresy, token i webhooki — zapisywane tylko na tym urządzeniu. */
    private void tokenDialog(Runnable then) {
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24), dp(8), dp(24), dp(8));
        TextView info = new TextView(act);
        info.setText(act.getString(R.string.ha_info));
        info.setTextColor(0xCCFFFFFF);
        box.addView(info);
        EditText local = field(box, act.getString(R.string.ha_local), KEY_LOCAL, "http://192.168.x.x:8123", false);
        EditText remote = field(box, act.getString(R.string.ha_remote), KEY_REMOTE, "https://….ui.nabu.casa", false);
        EditText in = field(box, act.getString(R.string.ha_token), KEY_TOKEN, "token", true);
        EditText hl = field(box, act.getString(R.string.ha_hook_local), KEY_HOOK_LOCAL,
                "http://…/api/webhook/…", true);
        EditText hc = field(box, act.getString(R.string.ha_hook_cloud), KEY_HOOK_CLOUD,
                "https://hooks.nabu.casa/…", true);
        android.widget.ScrollView sv = new android.widget.ScrollView(act);
        sv.addView(box);
        dialog().setTitle(R.string.ha_connection)
                .setView(sv)
                .setPositiveButton(R.string.save, (d, w) -> {
                    String tok = in.getText().toString().trim();
                    prefs.edit().putString(KEY_TOKEN, tok)
                            .putString(KEY_LOCAL, local.getText().toString().trim())
                            .putString(KEY_REMOTE, remote.getText().toString().trim())
                            .putString(KEY_HOOK_LOCAL, hl.getText().toString().trim())
                            .putString(KEY_HOOK_CLOUD, hc.getText().toString().trim())
                            .apply();
                    preferred = 0;
                    configChanged();
                    if (tok.isEmpty() || !configured()) return;
                    new Thread(() -> {
                        String msg;
                        try {
                            request("GET", "/api/", null);
                            msg = act.getString(R.string.ha_ok);
                        } catch (SecurityException e) {
                            msg = act.getString(R.string.ha_rejected);
                        } catch (Exception e) {
                            msg = act.getString(R.string.ha_unreachable);
                        }
                        String m = msg;
                        ui.post(() -> {
                            android.widget.Toast.makeText(act, m, android.widget.Toast.LENGTH_LONG).show();
                            refreshNow();
                            if (then != null) then.run();
                        });
                    }).start();
                })
                .setNeutralButton(R.string.clear_all, (d, w) -> {
                    prefs.edit().remove(KEY_TOKEN).remove(KEY_LOCAL).remove(KEY_REMOTE)
                            .remove(KEY_HOOK_LOCAL).remove(KEY_HOOK_CLOUD).apply();
                    configChanged();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void pickEntity() {
        new Thread(() -> {
            List<String[]> items = new ArrayList<>();
            String err = null;
            try {
                JSONArray all = new JSONArray(request("GET", "/api/states", null));
                for (int i = 0; i < all.length(); i++) {
                    JSONObject o = all.getJSONObject(i);
                    String id = o.getString("entity_id");
                    String dom = id.substring(0, id.indexOf('.'));
                    boolean ok = false;
                    for (String d : DOMAINS) if (d.equals(dom)) ok = true;
                    if (!ok) continue;
                    JSONObject at = o.optJSONObject("attributes");
                    String fn = at != null ? at.optString("friendly_name", id) : id;
                    items.add(new String[]{id, fn});
                }
                items.sort((a, b) -> {
                    int pa = a[0].startsWith("cover.") ? 0 : 1, pb = b[0].startsWith("cover.") ? 0 : 1;
                    return pa != pb ? pa - pb : a[1].compareToIgnoreCase(b[1]);
                });
            } catch (SecurityException e) {
                err = act.getString(R.string.ha_rejected);
            } catch (Exception e) {
                err = act.getString(R.string.ha_unreachable);
            }
            String e2 = err;
            ui.post(() -> {
                if (e2 != null) {
                    android.widget.Toast.makeText(act, e2, android.widget.Toast.LENGTH_LONG).show();
                    return;
                }
                showPicker(items);
            });
        }).start();
    }

    private void showPicker(List<String[]> items) {
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(8), dp(16), 0);
        EditText search = new EditText(act);
        search.setHint(R.string.search_hint);
        search.setSingleLine(true);
        box.addView(search);
        ListView list = new ListView(act);
        List<String[]> shown = new ArrayList<>(items);
        List<String> labels = new ArrayList<>();
        for (String[] it : shown) labels.add(it[1] + "\n" + it[0]);
        ArrayAdapter<String> ad = new ArrayAdapter<>(act, android.R.layout.simple_list_item_1, labels);
        list.setAdapter(ad);
        box.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(360)));
        AlertDialog d = dialog().setTitle(R.string.pick_entity).setView(box).setNegativeButton(R.string.cancel, null).create();
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(Editable s) {
                String q = s.toString().toLowerCase(Locale.ROOT).trim();
                shown.clear();
                labels.clear();
                for (String[] it : items) {
                    if (q.isEmpty() || it[0].toLowerCase(Locale.ROOT).contains(q) || it[1].toLowerCase(Locale.ROOT).contains(q)) {
                        shown.add(it);
                        labels.add(it[1] + "\n" + it[0]);
                    }
                }
                ad.notifyDataSetChanged();
            }
        });
        list.setOnItemClickListener((p, v, pos, id) -> {
            d.dismiss();
            String[] it = shown.get(pos);
            boolean risky = it[0].startsWith("cover.") || it[0].startsWith("lock.");
            tileDialog(new Tile(it[0], it[1], risky ? HOLD_S : 0), true);
        });
        d.show();
    }

    private void editTile(Tile tile) {
        tileDialog(tile, false);
    }

    private void tileDialog(Tile tile, boolean isNew) {
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24), dp(8), dp(24), 0);
        TextView ent = new TextView(act);
        ent.setText(tile.entity);
        ent.setTextColor(0x99FFFFFF);
        box.addView(ent);
        EditText name = new EditText(act);
        name.setHint(R.string.tile_name);
        name.setSingleLine(true);
        name.setText(tile.label);
        box.addView(name);
        CheckBox hold = new CheckBox(act);
        hold.setText(act.getString(R.string.require_hold));
        hold.setChecked(tile.hold > 0);
        if (!readOnly(tile.entity)) box.addView(hold);
        dialog().setTitle(isNew ? act.getString(R.string.new_ha_button) : act.getString(R.string.edit_button))
                .setView(box)
                .setPositiveButton(R.string.save, (d, w) -> {
                    List<Tile> list = tiles();
                    String label = name.getText().toString().trim();
                    Tile nt = new Tile(tile.entity, label.isEmpty() ? tile.entity : label, hold.isChecked() ? HOLD_S : 0);
                    boolean replaced = false;
                    for (int i = 0; i < list.size(); i++) {
                        if (list.get(i).entity.equals(tile.entity)) {
                            list.set(i, nt);
                            replaced = true;
                        }
                    }
                    if (!replaced) list.add(nt);
                    save(list);
                    onChanged.run();
                    refreshNow();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void removeTile(String entity) {
        List<Tile> list = tiles();
        list.removeIf(t -> t.entity.equals(entity));
        save(list);
        refreshers.remove(entity);
        onChanged.run();
    }

    // ------------------------------------------------------------ dla innych części launchera

    /** Klatka z kamery HA (w tle); null, gdy się nie udało. */
    private android.graphics.Bitmap snapshot(String entity, int maxW) {
        try {
            byte[] b = requestBytes("GET", "/api/camera_proxy/" + entity, null);
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeByteArray(b, 0, b.length, o);
            int sample = 1;
            while (o.outWidth / (sample * 2) >= maxW) sample *= 2;
            o = new android.graphics.BitmapFactory.Options();
            o.inSampleSize = sample;
            return android.graphics.BitmapFactory.decodeByteArray(b, 0, b.length, o);
        } catch (Exception e) {
            return null;
        }
    }

    /** Podgląd kamery na pełnym ekranie, odświeżany co sekundę, dopóki okno jest otwarte. */
    private void showCamera(Tile tile) {
        ImageView img = new ImageView(act);
        img.setScaleType(ImageView.ScaleType.FIT_CENTER);
        img.setBackgroundColor(Color.BLACK);
        android.graphics.Bitmap first = cams.get(tile.entity);
        if (first != null) img.setImageBitmap(first);
        android.app.Dialog d = new android.app.Dialog(act, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        d.setContentView(img);
        img.setOnClickListener(v -> d.dismiss());
        final boolean[] open = {true};
        d.setOnDismissListener(x -> open[0] = false);
        Runnable[] loop = new Runnable[1];
        loop[0] = () -> {
            if (!open[0]) return;
            new Thread(() -> {
                android.graphics.Bitmap b = snapshot(tile.entity, 1920);
                ui.post(() -> {
                    if (b != null && open[0]) img.setImageBitmap(b);
                    if (open[0]) ui.postDelayed(loop[0], 1000);
                });
            }).start();
        };
        d.show();
        loop[0].run();
    }

    /** Lista encji z podanych domen: {entity_id, friendly_name}, posortowana po nazwie (wynik w wątku UI). */
    void fetchEntities(String[] domains, boolean quiet, java.util.function.Consumer<List<String[]>> cb) {
        if (demo) {
            List<String[]> l = new ArrayList<>();
            for (String[] d : DEMO) for (String dom : domains) if (d[0].startsWith(dom + ".")) l.add(new String[]{d[0], d[0]});
            for (String dom : domains) if (dom.equals("weather")) l.add(new String[]{"weather.home", "Home"});
            cb.accept(l);
            return;
        }
        new Thread(() -> {
            List<String[]> items = new ArrayList<>();
            String err = null;
            try {
                JSONArray all = new JSONArray(request("GET", "/api/states", null));
                for (int i = 0; i < all.length(); i++) {
                    JSONObject o = all.getJSONObject(i);
                    String id = o.getString("entity_id");
                    for (String d : domains) {
                        if (!id.startsWith(d + ".")) continue;
                        JSONObject at = o.optJSONObject("attributes");
                        items.add(new String[]{id, at != null ? at.optString("friendly_name", id) : id});
                    }
                }
                items.sort((a, b) -> a[1].compareToIgnoreCase(b[1]));
            } catch (SecurityException e) {
                err = act.getString(R.string.ha_rejected);
            } catch (Exception e) {
                err = act.getString(R.string.ha_unreachable);
            }
            String e2 = err;
            ui.post(() -> {
                if (e2 == null) cb.accept(items);
                else if (!quiet) android.widget.Toast.makeText(act, e2, android.widget.Toast.LENGTH_LONG).show();
            });
        }).start();
    }

    /** Aktualny stan encji (wynik w wątku UI; null, gdy brak połączenia). */
    void fetchState(String entity, java.util.function.Consumer<JSONObject> cb) {
        if (demo) {
            try {
                cb.accept(entity.startsWith("weather.")
                        ? new JSONObject("{\"state\":\"partlycloudy\",\"attributes\":{\"temperature\":7,\"temperature_unit\":\"°C\"}}")
                        : states.get(entity));
            } catch (Exception e) {
                cb.accept(null);
            }
            return;
        }
        if (!configured()) {
            cb.accept(null);
            return;
        }
        new Thread(() -> {
            JSONObject r = null;
            try {
                r = new JSONObject(request("GET", "/api/states/" + entity, null));
            } catch (Exception ignored) {
            }
            JSONObject r2 = r;
            ui.post(() -> cb.accept(r2));
        }).start();
    }

    /** Przełącza / uruchamia encję w tle; cb dostaje null przy sukcesie albo komunikat błędu. */
    void run(String entity, java.util.function.Consumer<String> cb) {
        new Thread(() -> {
            String err = toggle(entity);
            ui.post(() -> {
                refreshNow();
                cb.accept(err);
            });
        }).start();
    }

    /** Nazwa kafelka dla encji (albo sama encja). */
    String labelOf(String entity) {
        for (Tile t : tiles()) if (t.entity.equals(entity)) return t.label;
        return entity;
    }

    /** Opis stanu pogody, np. „☁ 7°C · Pochmurno”; pusty, gdy brak danych. */
    String weatherText(JSONObject st) {
        if (st == null) return "";
        JSONObject at = st.optJSONObject("attributes");
        String c = st.optString("state");
        String[] in = cond(c);
        if (in == null) return "";
        String temp = "";
        if (at != null && at.has("temperature")) {
            double t = at.optDouble("temperature");
            temp = Math.round(t) + at.optString("temperature_unit", "°") + "  ";
        }
        return in[0] + "  " + temp + in[1];
    }

    /** Ikona i nazwa warunków pogodowych HA; null = brak danych. */
    String[] cond(String c) {
        String icon, name;
        switch (c) {
            case "sunny": icon = "☀"; name = act.getString(R.string.w_sunny); break;
            case "clear-night": icon = "☾"; name = act.getString(R.string.w_clear_night); break;
            case "partlycloudy": icon = "⛅"; name = act.getString(R.string.w_partlycloudy); break;
            case "cloudy": icon = "☁"; name = act.getString(R.string.w_cloudy); break;
            case "fog": icon = "🌫"; name = act.getString(R.string.w_fog); break;
            case "rainy": icon = "🌧"; name = act.getString(R.string.w_rainy); break;
            case "pouring": icon = "🌧"; name = act.getString(R.string.w_pouring); break;
            case "snowy": icon = "❄"; name = act.getString(R.string.w_snowy); break;
            case "snowy-rainy": icon = "🌨"; name = act.getString(R.string.w_snowy_rainy); break;
            case "hail": icon = "🌨"; name = act.getString(R.string.w_hail); break;
            case "lightning": case "lightning-rainy": icon = "⛈"; name = act.getString(R.string.w_lightning); break;
            case "windy": case "windy-variant": icon = "💨"; name = act.getString(R.string.w_windy); break;
            case "unavailable": case "unknown": case "": return null;
            default: icon = "•"; name = c;
        }
        return new String[]{icon, name};
    }

    // ------------------------------------------------------------ stany, kalendarz, WebSocket

    /** Stany kilku encji naraz; null, gdy żadna nie odpowiedziała (brak połączenia). */
    void fetchStates(List<String> ids, java.util.function.Consumer<Map<String, JSONObject>> cb) {
        if (demo) {
            Map<String, JSONObject> m = new HashMap<>();
            for (String id : ids) if (states.get(id) != null) m.put(id, states.get(id));
            cb.accept(m);
            return;
        }
        if (!configured()) {
            cb.accept(null);
            return;
        }
        new Thread(() -> {
            Map<String, JSONObject> m = new HashMap<>();
            boolean ok = false;
            for (String id : ids) {
                try {
                    m.put(id, new JSONObject(request("GET", "/api/states/" + id, null)));
                    ok = true;
                } catch (SecurityException e) {
                    break;
                } catch (Exception ignored) {
                }
            }
            Map<String, JSONObject> r = ok ? m : null;
            ui.post(() -> cb.accept(r));
        }).start();
    }

    /**
     * Wydarzenia z kalendarzy HA na najbliższe dni, posortowane po początku. only = jedna encja
     * albo null (wszystkie kalendarze). Każde wydarzenie dostaje pola _start, _end (ms), _allday, _cal.
     * cb: lista albo null przy błędzie.
     */
    void calendarEvents(String only, int days, java.util.function.Consumer<List<JSONObject>> cb) {
        if (!configured() || demo) {
            cb.accept(null);
            return;
        }
        new Thread(() -> {
            List<JSONObject> out = new ArrayList<>();
            try {
                List<String[]> cals = new ArrayList<>();
                if (only != null) cals.add(new String[]{only, only});
                else {
                    JSONArray a = new JSONArray(request("GET", "/api/calendars", null));
                    for (int i = 0; i < a.length(); i++)
                        cals.add(new String[]{a.getJSONObject(i).getString("entity_id"), a.getJSONObject(i).optString("name")});
                }
                java.time.ZoneId zone = java.time.ZoneId.systemDefault();
                java.time.OffsetDateTime now = java.time.OffsetDateTime.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
                String q = "?start=" + java.net.URLEncoder.encode(now.toString(), "UTF-8")
                        + "&end=" + java.net.URLEncoder.encode(now.plusDays(days).toString(), "UTF-8");
                long nowMs = System.currentTimeMillis();
                for (String[] c : cals) {
                    JSONArray ev = new JSONArray(request("GET", "/api/calendars/" + c[0] + q, null));
                    for (int i = 0; i < ev.length(); i++) {
                        JSONObject e = ev.getJSONObject(i);
                        long[] st = when(e.optJSONObject("start"), zone), en = when(e.optJSONObject("end"), zone);
                        if (st == null) continue;
                        long end = en != null ? en[0] : st[0];
                        if (end <= nowMs && end != st[0]) continue;
                        e.put("_start", st[0]).put("_end", end).put("_allday", st[1] == 1).put("_cal", c[1]);
                        out.add(e);
                    }
                }
                out.sort((x, y) -> Long.compare(x.optLong("_start"), y.optLong("_start")));
            } catch (Exception e) {
                out = null;
            }
            List<JSONObject> r = out;
            ui.post(() -> cb.accept(r));
        }).start();
    }

    /** {czas w ms, 1 gdy cały dzień} z pola start/end wydarzenia. */
    private static long[] when(JSONObject t, java.time.ZoneId zone) {
        if (t == null) return null;
        try {
            if (t.has("dateTime"))
                return new long[]{java.time.OffsetDateTime.parse(t.getString("dateTime")).toInstant().toEpochMilli(), 0};
            if (t.has("date"))
                return new long[]{java.time.LocalDate.parse(t.getString("date")).atStartOfDay(zone).toInstant().toEpochMilli(), 1};
        } catch (Exception ignored) {
        }
        return null;
    }

    /** Polecenie WebSocket API (synchronicznie — wywoływać poza wątkiem UI). */
    Object ws(JSONObject msg) throws Exception {
        if (!configured() || demo) throw new Exception(act.getString(R.string.ha_no_address));
        String local = pref(KEY_LOCAL), remote = pref(KEY_REMOTE);
        String[] bases = preferred == 0 ? new String[]{local, remote} : new String[]{remote, local};
        Exception last = new Exception(act.getString(R.string.ha_no_address));
        for (String base : bases) {
            if (base.isEmpty()) continue;
            try {
                return HaSocket.call(base, token(), msg, base.equals(local) ? 2000 : 8000);
            } catch (SecurityException e) {
                throw e;
            } catch (Exception e) {
                last = e;
            }
        }
        throw last;
    }

    // ------------------------------------------------------------ Assist i prognoza

    /** Komenda do Assist (POST /api/conversation/process). cb: {odpowiedź, błąd} — jedno z nich null. */
    void converse(String text, java.util.function.Consumer<String[]> cb) {
        if (demo) {
            ui.postDelayed(() -> cb.accept(new String[]{act.getString(R.string.demo_assist_reply), null}), 600);
            return;
        }
        new Thread(() -> {
            String reply = null, err = null;
            try {
                JSONObject body = new JSONObject().put("text", text)
                        .put("language", java.util.Locale.getDefault().getLanguage());
                JSONObject r = new JSONObject(new String(
                        requestBytes("POST", "/api/conversation/process", body.toString(), 15000, 20000), "UTF-8"));
                JSONObject sp = r.optJSONObject("response");
                sp = sp == null ? null : sp.optJSONObject("speech");
                sp = sp == null ? null : sp.optJSONObject("plain");
                reply = sp == null ? "" : sp.optString("speech", "");
            } catch (Exception e) {
                err = e.getMessage() != null ? e.getMessage() : e.toString();
            }
            String a = reply, b = err;
            ui.post(() -> cb.accept(new String[]{a, b}));
        }).start();
    }

    /**
     * Prognoza: weather.get_forecasts (HA 2023.9+), a dla starszych atrybut „forecast”.
     * type: "hourly" albo "daily". cb dostaje listę (może być pusta) albo null przy błędzie.
     */
    void forecast(String entity, String type, java.util.function.Consumer<org.json.JSONArray> cb) {
        if (demo) {
            try {
                org.json.JSONArray a = new org.json.JSONArray();
                String[] cs = {"partlycloudy", "cloudy", "rainy", "rainy", "cloudy", "sunny", "sunny", "partlycloudy"};
                long t = System.currentTimeMillis();
                for (int i = 0; i < 8; i++) {
                    long when = type.equals("daily") ? t + i * 86_400_000L : t + (i + 1) * 3_600_000L;
                    a.put(new JSONObject().put("datetime", new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:00:00Z",
                                    java.util.Locale.ROOT).format(new java.util.Date(when)))
                            .put("condition", cs[i]).put("temperature", 7 - i % 3 + (type.equals("daily") ? 3 : 0))
                            .put("templow", 1 + i % 2).put("precipitation_probability", i * 10 % 70));
                }
                cb.accept(a);
            } catch (Exception e) {
                cb.accept(null);
            }
            return;
        }
        new Thread(() -> {
            org.json.JSONArray out = null;
            try {
                JSONObject body = new JSONObject().put("entity_id", entity).put("type", type);
                JSONObject r = new JSONObject(new String(requestBytes("POST",
                        "/api/services/weather/get_forecasts?return_response", body.toString(), 4000, 10000), "UTF-8"));
                JSONObject sr = r.optJSONObject("service_response");
                JSONObject e = sr == null ? null : sr.optJSONObject(entity);
                out = e == null ? null : e.optJSONArray("forecast");
            } catch (Exception ignored) {
            }
            if (out == null) { // starsze HA: prognoza w atrybutach encji
                try {
                    JSONObject st = new JSONObject(request("GET", "/api/states/" + entity, null));
                    JSONObject at = st.optJSONObject("attributes");
                    out = at == null ? null : at.optJSONArray("forecast");
                } catch (Exception ignored) {
                }
            }
            org.json.JSONArray o = out;
            ui.post(() -> cb.accept(o));
        }).start();
    }

    void clearViews() {
        refreshers.clear();
    }

    private static int blend(int a, int b, float p) {
        p = Math.max(0f, Math.min(1f, p));
        int r = 0;
        for (int sh = 0; sh <= 24; sh += 8) {
            int ca = (a >>> sh) & 0xFF, cb = (b >>> sh) & 0xFF;
            r |= ((int) (ca + (cb - ca) * p) & 0xFF) << sh;
        }
        return r;
    }
}
