package pl.kakaki.autolauncher;

import android.app.Activity;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/**
 * Pasek „Teraz gra”: tytuł, wykonawca, okładka i przyciski z dowolnej aplikacji muzycznej
 * (Spotify, YouTube Music, SmartTube…) przez systemowe sesje multimediów.
 * Wymaga dostępu do powiadomień (NotifService) — bez niego pasek jest ukryty.
 */
class MediaCard {
    final LinearLayout view;
    private final Activity act;
    private final MediaSessionManager msm;
    private final ImageView art, play;
    private final TextView title, artist;
    private MediaController ctrl;
    private boolean started;
    /** Wywoływane, gdy pasek się pokazuje albo chowa (np. żeby zrobić miejsce w lewym panelu). */
    Runnable onVisibility;
    /** Po pauzie pasek zostaje chwilę (żeby można było wznowić), potem wracają statystyki. */
    private static final long PAUSED_KEEP = 60_000;
    /** kiedy muzyka przestała grać (0 = gra albo nie widzieliśmy, żeby grała) */
    private long pausedAt;
    private boolean wasPlaying;
    private final Runnable recheck = this::update;

    private final MediaController.Callback cb = new MediaController.Callback() {
        @Override
        public void onMetadataChanged(MediaMetadata m) {
            update();
        }

        @Override
        public void onPlaybackStateChanged(PlaybackState s) {
            update();
        }

        @Override
        public void onSessionDestroyed() {
            pickFrom(null);
        }
    };

    private final MediaSessionManager.OnActiveSessionsChangedListener sessions = this::pickFrom;

    MediaCard(Activity act) {
        this.act = act;
        msm = (MediaSessionManager) act.getSystemService(Activity.MEDIA_SESSION_SERVICE);
        view = new LinearLayout(act);
        view.setGravity(Gravity.CENTER_VERTICAL);
        view.setPadding(dp(8), dp(6), dp(6), dp(6));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x1FFFFFFF);
        bg.setCornerRadius(dp(16));
        view.setBackground(bg);
        view.setVisibility(View.GONE);

        art = new ImageView(act);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        art.setClipToOutline(true);
        GradientDrawable ab = new GradientDrawable();
        ab.setColor(0x33FFFFFF);
        ab.setCornerRadius(dp(10));
        art.setBackground(ab);
        view.addView(art, new LinearLayout.LayoutParams(dp(44), dp(44)));

        LinearLayout txt = new LinearLayout(act);
        txt.setOrientation(LinearLayout.VERTICAL);
        txt.setPadding(dp(10), 0, dp(4), 0);
        title = label(txt, 14, Color.WHITE);
        artist = label(txt, 12, 0xB3FFFFFF);
        view.addView(txt, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        view.setOnClickListener(v -> openApp());

        btn(R.drawable.ic_prev, v -> { if (ctrl != null) ctrl.getTransportControls().skipToPrevious(); });
        play = btn(R.drawable.ic_play, v -> {
            if (ctrl == null) return;
            if (isPlaying()) ctrl.getTransportControls().pause();
            else ctrl.getTransportControls().play();
        });
        btn(R.drawable.ic_next, v -> { if (ctrl != null) ctrl.getTransportControls().skipToNext(); });
    }

    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, act.getResources().getDisplayMetrics());
    }

    private TextView label(LinearLayout parent, int sp, int color) {
        TextView t = new TextView(act);
        t.setTextColor(color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        parent.addView(t);
        return t;
    }

    private ImageView btn(int icon, View.OnClickListener click) {
        ImageView b = new ImageView(act);
        b.setImageResource(icon);
        b.setImageTintList(ColorStateList.valueOf(Color.WHITE));
        b.setPadding(dp(6), dp(6), dp(6), dp(6));
        b.setOnClickListener(click);
        view.addView(b, new LinearLayout.LayoutParams(dp(36), dp(36)));
        return b;
    }

    void start() {
        started = true;
        if (!NotifService.enabled(act)) {
            setShown(false);
            return;
        }
        try {
            msm.removeOnActiveSessionsChangedListener(sessions);
            msm.addOnActiveSessionsChangedListener(sessions, NotifService.component(act));
            pickFrom(msm.getActiveSessions(NotifService.component(act)));
        } catch (SecurityException e) {
            setShown(false);
        }
    }

    void stop() {
        started = false;
        try {
            msm.removeOnActiveSessionsChangedListener(sessions);
        } catch (Exception ignored) {
        }
        if (ctrl != null) ctrl.unregisterCallback(cb);
        ctrl = null;
    }

    private void pickFrom(List<MediaController> list) {
        if (!started) return;
        if (list == null) {
            try {
                list = msm.getActiveSessions(NotifService.component(act));
            } catch (SecurityException e) {
                setShown(false);
                return;
            }
        }
        MediaController best = null;
        for (MediaController c : list) {
            PlaybackState s = c.getPlaybackState();
            if (s != null && s.getState() == PlaybackState.STATE_PLAYING) {
                best = c;
                break;
            }
            if (best == null && c.getMetadata() != null) best = c;
        }
        if (ctrl != null && (best == null || !best.getSessionToken().equals(ctrl.getSessionToken()))) {
            ctrl.unregisterCallback(cb);
            ctrl = null;
        }
        if (best != null && ctrl == null) {
            ctrl = best;
            ctrl.registerCallback(cb);
        }
        update();
    }

    private boolean isPlaying() {
        PlaybackState s = ctrl != null ? ctrl.getPlaybackState() : null;
        return s != null && (s.getState() == PlaybackState.STATE_PLAYING || s.getState() == PlaybackState.STATE_BUFFERING);
    }

    private void update() {
        MediaMetadata m = ctrl != null ? ctrl.getMetadata() : null;
        if (m == null) {
            setShown(false);
            return;
        }
        CharSequence t = m.getText(MediaMetadata.METADATA_KEY_TITLE);
        CharSequence a = m.getText(MediaMetadata.METADATA_KEY_ARTIST);
        if (a == null) a = m.getText(MediaMetadata.METADATA_KEY_ALBUM);
        title.setText(t != null ? t : ctrl.getPackageName());
        artist.setText(a != null ? a : "");
        artist.setVisibility(a != null && a.length() > 0 ? View.VISIBLE : View.GONE);
        Bitmap b = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if (b == null) b = m.getBitmap(MediaMetadata.METADATA_KEY_ART);
        if (b == null) b = m.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
        if (b != null) art.setImageBitmap(b);
        else {
            try {
                art.setImageDrawable(act.getPackageManager().getApplicationIcon(ctrl.getPackageName()));
            } catch (Exception e) {
                art.setImageDrawable(null);
            }
        }
        boolean playing = isPlaying();
        play.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
        view.removeCallbacks(recheck);
        if (playing) {
            wasPlaying = true;
            pausedAt = 0;
            setShown(true);
            return;
        }
        if (!wasPlaying) { // wstrzymana od początku (np. po restarcie launchera) — nie zasłaniaj statystyk
            setShown(false);
            return;
        }
        long now = System.currentTimeMillis();
        if (pausedAt == 0) pausedAt = now;
        long left = PAUSED_KEEP - (now - pausedAt);
        if (left <= 0) {
            wasPlaying = false;
            pausedAt = 0;
            setShown(false);
            return;
        }
        setShown(true);
        view.postDelayed(recheck, left + 100);
    }

    private void setShown(boolean on) {
        int v = on ? View.VISIBLE : View.GONE;
        if (view.getVisibility() == v) return;
        view.setVisibility(v);
        if (onVisibility != null) onVisibility.run();
    }

    private void openApp() {
        if (ctrl == null) return;
        try {
            if (ctrl.getSessionActivity() != null) {
                ctrl.getSessionActivity().send();
                return;
            }
        } catch (Exception ignored) {
        }
        Intent i = act.getPackageManager().getLaunchIntentForPackage(ctrl.getPackageName());
        if (i != null) act.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }
}
