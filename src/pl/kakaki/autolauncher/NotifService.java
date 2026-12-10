package pl.kakaki.autolauncher;

import android.app.Notification;
import android.content.ComponentName;
import android.content.Context;
import android.os.Bundle;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

/**
 * Dostęp do powiadomień: potrzebny do paska „Teraz gra” (sesje multimediów innych aplikacji)
 * i do wyświetlania powiadomień z aplikacji Home Assistant na ekranie launchera.
 * Użytkownik włącza go w ustawieniach Androida; launcher niczego nie wysyła dalej.
 */
public class NotifService extends NotificationListenerService {
    interface Listener {
        void onSessionsAccess();

        void onNotification(String pkg, String title, String text);
    }

    static Listener listener;

    static ComponentName component(Context c) {
        return new ComponentName(c, NotifService.class);
    }

    static boolean enabled(Context c) {
        String s = Settings.Secure.getString(c.getContentResolver(), "enabled_notification_listeners");
        return s != null && s.contains(component(c).flattenToString());
    }

    @Override
    public void onListenerConnected() {
        if (listener != null) listener.onSessionsAccess();
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (listener == null || sbn.isOngoing()) return;
        Bundle ex = sbn.getNotification().extras;
        CharSequence title = ex.getCharSequence(Notification.EXTRA_TITLE);
        CharSequence text = ex.getCharSequence(Notification.EXTRA_TEXT);
        if (title == null && text == null) return;
        listener.onNotification(sbn.getPackageName(), title == null ? "" : title.toString(),
                text == null ? "" : text.toString());
    }
}
