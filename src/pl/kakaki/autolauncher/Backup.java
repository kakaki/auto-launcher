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

    /** Stan chwilowy, a nie ustawienie — nie trafia do żadnej kopii ani profilu. */
    static boolean transientKey(String k) {
        return k.equals("arrive_away") || k.equals("update_last") || k.equals("start_boot")
                || k.startsWith("data_") || k.equals("sun_down") || k.equals("cloud_hash") || k.equals("cloud_last");
    }

    /** Połączenie z HA — zostaje na urządzeniu przy kopii w HA i przy zmianie profilu. */
    static boolean connectionKey(String k) {
        return k.equals("ha_token") || k.equals("ha_local") || k.equals("ha_remote");
    }

    static String export(SharedPreferences p) throws Exception {
        return export(p, k -> false);
    }

    static String export(SharedPreferences p, java.util.function.Predicate<String> skip) throws Exception {
        JSONObject out = new JSONObject();
        for (Map.Entry<String, ?> e : new java.util.TreeMap<>(p.getAll()).entrySet()) {
            if (transientKey(e.getKey()) || skip.test(e.getKey())) continue;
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
        return restore(p, json, k -> false);
    }

    /** Jak wyżej, ale klucze spełniające keep (i stany chwilowe) zostają bez zmian. */
    static int restore(SharedPreferences p, String json, java.util.function.Predicate<String> keep) throws Exception {
        JSONObject root = new JSONObject(json);
        if (!"pl.kakaki.autolauncher".equals(root.optString("app"))) throw new IllegalArgumentException("not a backup");
        JSONObject in = root.getJSONObject("prefs");
        Map<String, ?> before = p.getAll();
        SharedPreferences.Editor e = p.edit().clear();
        for (Map.Entry<String, ?> b : before.entrySet()) {
            String k = b.getKey();
            if (!keep.test(k) && !transientKey(k)) continue;
            Object v = b.getValue();
            if (v instanceof String) e.putString(k, (String) v);
            else if (v instanceof Integer) e.putInt(k, (Integer) v);
            else if (v instanceof Long) e.putLong(k, (Long) v);
            else if (v instanceof Boolean) e.putBoolean(k, (Boolean) v);
            else if (v instanceof Float) e.putFloat(k, (Float) v);
            else if (v instanceof Set) {
                Set<String> s = new HashSet<>();
                for (Object x : (Set<?>) v) s.add(String.valueOf(x));
                e.putStringSet(k, s);
            }
        }
        int n = 0;
        for (Iterator<String> it = in.keys(); it.hasNext(); ) {
            String k = it.next();
            if (keep.test(k) || transientKey(k)) continue;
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
