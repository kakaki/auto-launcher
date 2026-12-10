package pl.kakaki.autolauncher;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

/**
 * Kopia wszystkich ustawień launchera (kafelki, kolejność, foldery, motyw, połączenie HA) jako JSON.
 * Uwaga: kopia zawiera token HA — plik trzeba trzymać prywatnie.
 */
final class Backup {
    private Backup() {
    }

    static String export(SharedPreferences p) throws Exception {
        JSONObject out = new JSONObject();
        for (Map.Entry<String, ?> e : p.getAll().entrySet()) {
            if (e.getKey().equals("arrive_away")) continue; // stan chwilowy, nie ustawienie
            Object v = e.getValue();
            JSONObject o = new JSONObject();
            if (v instanceof String) o.put("t", "s").put("v", v);
            else if (v instanceof Integer) o.put("t", "i").put("v", v);
            else if (v instanceof Long) o.put("t", "l").put("v", v);
            else if (v instanceof Boolean) o.put("t", "b").put("v", v);
            else if (v instanceof Float) o.put("t", "f").put("v", (double) (Float) v);
            else if (v instanceof Set) {
                JSONArray a = new JSONArray();
                for (Object x : (Set<?>) v) a.put(String.valueOf(x));
                o.put("t", "set").put("v", a);
            } else continue;
            out.put(e.getKey(), o);
        }
        return new JSONObject().put("app", "pl.kakaki.autolauncher").put("v", 1).put("prefs", out).toString(1);
    }

    /** Zastępuje wszystkie ustawienia tymi z kopii; zwraca liczbę przywróconych kluczy. */
    static int restore(SharedPreferences p, String json) throws Exception {
        JSONObject root = new JSONObject(json);
        if (!"pl.kakaki.autolauncher".equals(root.optString("app"))) throw new IllegalArgumentException("not a backup");
        JSONObject in = root.getJSONObject("prefs");
        SharedPreferences.Editor e = p.edit().clear();
        int n = 0;
        for (Iterator<String> it = in.keys(); it.hasNext(); ) {
            String k = it.next();
            JSONObject o = in.getJSONObject(k);
            switch (o.optString("t")) {
                case "s": e.putString(k, o.getString("v")); break;
                case "i": e.putInt(k, o.getInt("v")); break;
                case "l": e.putLong(k, o.getLong("v")); break;
                case "b": e.putBoolean(k, o.getBoolean("v")); break;
                case "f": e.putFloat(k, (float) o.getDouble("v")); break;
                case "set": {
                    Set<String> s = new HashSet<>();
                    JSONArray a = o.getJSONArray("v");
                    for (int i = 0; i < a.length(); i++) s.add(a.getString(i));
                    e.putStringSet(k, s);
                    break;
                }
                default: continue;
            }
            n++;
        }
        e.commit();
        return n;
    }
}
