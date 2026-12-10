package pl.kakaki.autolauncher;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

/**
 * Ustawianie połączenia z Home Assistant przez adb (bez przepisywania długich adresów):
 *
 *   adb shell am broadcast -a pl.kakaki.autolauncher.CONFIG -n pl.kakaki.autolauncher/.ConfigReceiver \
 *       --es ha_local 'http://192.168.1.10:8123' --es ha_remote 'https://....ui.nabu.casa' \
 *       --es ha_token '...' --es ha_hook_local '...' --es ha_hook_cloud '...'
 *       --es ha_tiles '[{"e":"cover.brama","n":"Brama","h":3}]'
 *
 * Kopia wszystkich ustawień (tools/backup.sh): --ez export true zwraca JSON w base64 w wyniku,
 * --es import_b64 '<base64>' zastępuje ustawienia tymi z kopii.
 *
 * W manifeście odbiornik wymaga uprawnienia DUMP, które ma powłoka adb, a zwykłe aplikacje nie —
 * żadna inna aplikacja na urządzeniu nie podmieni adresu HA (i nie przechwyci tokenu).
 * Pusty tekst ('') kasuje wartość; pominięty klucz zostaje bez zmian.
 */
public class ConfigReceiver extends BroadcastReceiver {
    private static final String[] KEYS = {"ha_local", "ha_remote", "ha_token", "ha_hook_local", "ha_hook_cloud",
            // kafelki: JSON [{"e":"cover.brama","n":"Brama","h":3}, ...]; średnie: "ha:cover.brama|ha:light.x"
            "ha_tiles", "medium"};

    @Override
    public void onReceive(Context ctx, Intent in) {
        SharedPreferences p = ctx.getSharedPreferences("launcher", Context.MODE_PRIVATE);
        try {
            if (in.getBooleanExtra("export", false)) {
                setResultData(android.util.Base64.encodeToString(
                        Backup.export(p).getBytes("UTF-8"), android.util.Base64.NO_WRAP));
                return;
            }
            if (in.hasExtra("import_b64")) {
                String json = new String(android.util.Base64.decode(in.getStringExtra("import_b64"),
                        android.util.Base64.DEFAULT), "UTF-8");
                setResultData("restored: " + Backup.restore(p, json) + " settings (restart the launcher)");
                return;
            }
        } catch (Exception ex) {
            setResultData("error: " + ex.getMessage());
            return;
        }
        SharedPreferences.Editor e = p.edit();
        StringBuilder done = new StringBuilder();
        for (String k : KEYS) {
            if (!in.hasExtra(k)) continue;
            String v = in.getStringExtra(k);
            if (v == null || v.trim().isEmpty()) e.remove(k);
            else e.putString(k, v.trim());
            done.append(done.length() == 0 ? "" : ", ").append(k);
        }
        e.commit();
        setResultData(done.length() == 0 ? "nothing changed" : "saved: " + done);
    }
}
