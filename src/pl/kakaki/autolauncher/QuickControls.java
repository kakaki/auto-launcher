package pl.kakaki.autolauncher;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.media.AudioManager;
import android.net.Uri;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

/**
 * Głośność i jasność bez wchodzenia w ustawienia. Jasność systemowa wymaga zgody
 * „Modyfikowanie ustawień systemu”; bez niej zmienia się tylko jasność ekranu launchera.
 */
class QuickControls {
    private final MainActivity act;

    QuickControls(MainActivity act) {
        this.act = act;
    }

    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, act.getResources().getDisplayMetrics());
    }

    void show() {
        AudioManager am = (AudioManager) act.getSystemService(Context.AUDIO_SERVICE);
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24), dp(12), dp(24), dp(4));

        int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        SeekBar vol = row(box, R.drawable.ic_volume, R.string.volume, max, am.getStreamVolume(AudioManager.STREAM_MUSIC));
        vol.setOnSeekBarChangeListener(new Change(p -> am.setStreamVolume(AudioManager.STREAM_MUSIC, p, AudioManager.FLAG_PLAY_SOUND)));

        boolean canWrite = Settings.System.canWrite(act);
        int cur = Settings.System.getInt(act.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 128);
        SeekBar bri = row(box, R.drawable.ic_brightness, R.string.brightness, 255, cur);
        bri.setOnSeekBarChangeListener(new Change(p -> {
            int v = Math.max(5, p);
            if (Settings.System.canWrite(act)) {
                Settings.System.putInt(act.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE,
                        Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
                Settings.System.putInt(act.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, v);
            } else { // bez zgody: tylko okno launchera
                android.view.WindowManager.LayoutParams lp = act.getWindow().getAttributes();
                lp.screenBrightness = v / 255f;
                act.getWindow().setAttributes(lp);
            }
        }));

        AlertDialog.Builder b = new AlertDialog.Builder(act, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(R.string.quick_controls)
                .setView(box)
                .setNegativeButton(R.string.close, null);
        if (!canWrite) {
            TextView note = new TextView(act);
            note.setText(R.string.brightness_need_access);
            note.setTextColor(0x99FFFFFF);
            note.setPadding(0, dp(4), 0, 0);
            box.addView(note);
            b.setNeutralButton(R.string.open_access, (d, w) -> {
                try {
                    act.startActivity(new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS,
                            Uri.parse("package:" + act.getPackageName())).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                } catch (Exception e) {
                    android.widget.Toast.makeText(act, R.string.settings_unavailable, android.widget.Toast.LENGTH_SHORT).show();
                }
            });
        }
        b.show();
    }

    private SeekBar row(LinearLayout box, int icon, int label, int max, int value) {
        TextView t = new TextView(act);
        t.setText(label);
        t.setTextColor(0xCCFFFFFF);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        t.setPadding(0, dp(10), 0, 0);
        box.addView(t);
        LinearLayout r = new LinearLayout(act);
        r.setGravity(Gravity.CENTER_VERTICAL);
        ImageView iv = new ImageView(act);
        iv.setImageResource(icon);
        iv.setImageTintList(android.content.res.ColorStateList.valueOf(Color.WHITE));
        r.addView(iv, new LinearLayout.LayoutParams(dp(36), dp(36)));
        SeekBar sb = new SeekBar(act);
        sb.setMax(max);
        sb.setProgress(value);
        sb.setPadding(dp(20), dp(18), dp(20), dp(18)); // duży obszar dotyku
        r.addView(sb, new LinearLayout.LayoutParams(dp(560), LinearLayout.LayoutParams.WRAP_CONTENT));
        box.addView(r);
        return sb;
    }

    private static class Change implements SeekBar.OnSeekBarChangeListener {
        private final java.util.function.IntConsumer f;

        Change(java.util.function.IntConsumer f) {
            this.f = f;
        }

        public void onProgressChanged(SeekBar s, int p, boolean user) {
            if (user) f.accept(p);
        }

        public void onStartTrackingTouch(SeekBar s) { }

        public void onStopTrackingTouch(SeekBar s) { }
    }
}
