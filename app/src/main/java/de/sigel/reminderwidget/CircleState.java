package de.sigel.reminderwidget;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.widget.RemoteViews;

import java.util.Calendar;

/**
 * Zustand und Darstellung des Kreises: Rot -> (Tippen) -> Gelb mit Countdown -> Grün.
 * Tippen bei Gelb oder Grün schaltet zurück auf Rot.
 *
 * Gespeichert wird nur der Zeitpunkt, zu dem bei Rot getippt wurde (0 = rot). Die Farbe
 * wird bei jeder Anzeige daraus berechnet: rot, wenn seitdem ein 4:00-Uhr-Stichtag lag,
 * sonst in den ersten 15 Minuten gelb und danach grün. Damit stimmen Countdown und Reset
 * auch dann, wenn das Handy zwischendurch ausgeschaltet war.
 */
final class CircleState {

    static final String ACTION_TOGGLE = "de.sigel.reminderwidget.TOGGLE";
    static final String ACTION_ALARM = "de.sigel.reminderwidget.ALARM";

    private static final int RESET_HOUR = 4;
    private static final long MINUTE_MS = 60_000L;
    private static final long YELLOW_MS = 15 * MINUTE_MS;

    private static final String PREFS = "circle";
    // Schlüsselname stammt aus Version 1.0 und bleibt, damit der Zustand ein Update übersteht.
    private static final String KEY_TAPPED_AT = "green_since";

    private CircleState() {}

    /** Letzter 4:00-Uhr-Zeitpunkt, der nicht in der Zukunft liegt. */
    static long lastResetBoundary(long now) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(now);
        c.set(Calendar.HOUR_OF_DAY, RESET_HOUR);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        if (c.getTimeInMillis() > now) {
            c.add(Calendar.DAY_OF_YEAR, -1);
        }
        return c.getTimeInMillis();
    }

    static long nextResetBoundary(long now) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(lastResetBoundary(now));
        c.add(Calendar.DAY_OF_YEAR, 1);
        return c.getTimeInMillis();
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Zeitpunkt des Tippens, oder 0, wenn der Kreis (wieder) rot ist. */
    private static long activeSince(Context ctx, long now) {
        long tappedAt = prefs(ctx).getLong(KEY_TAPPED_AT, 0L);
        // tappedAt > now: Uhr wurde zurückgestellt -> sicherheitshalber rot.
        boolean active = tappedAt > 0 && tappedAt >= lastResetBoundary(now) && tappedAt <= now;
        return active ? tappedAt : 0L;
    }

    /** Angefangene Restminuten der gelben Phase (15..1), 0 = Phase vorbei. */
    private static int minutesLeft(long tappedAt, long now) {
        long left = tappedAt + YELLOW_MS - now;
        return left <= 0 ? 0 : (int) ((left + MINUTE_MS - 1) / MINUTE_MS);
    }

    static void toggle(Context ctx) {
        long now = System.currentTimeMillis();
        boolean red = activeSince(ctx, now) == 0L;
        prefs(ctx).edit().putLong(KEY_TAPPED_AT, red ? now : 0L).apply();
    }

    /** Zeichnet alle Widgets neu und plant die nächste Änderung. */
    static void refreshAll(Context ctx) {
        AppWidgetManager mgr = AppWidgetManager.getInstance(ctx);
        int[] ids = mgr.getAppWidgetIds(new ComponentName(ctx, CircleWidgetProvider.class));
        render(ctx, mgr, ids);
    }

    private static void render(Context ctx, AppWidgetManager mgr, int[] ids) {
        long now = System.currentTimeMillis();
        long tappedAt = activeSince(ctx, now);
        boolean red = tappedAt == 0L;
        int minutes = red ? 0 : minutesLeft(tappedAt, now);
        boolean yellow = minutes > 0;
        if (red) {
            // Abgelaufenen Zeitstempel aufräumen.
            prefs(ctx).edit().putLong(KEY_TAPPED_AT, 0L).apply();
        }

        int circle;
        String description;
        if (red) {
            circle = R.drawable.circle_red;
            description = ctx.getString(R.string.state_red);
        } else if (yellow) {
            circle = R.drawable.circle_yellow;
            description = ctx.getString(R.string.state_yellow, minutes);
        } else {
            circle = R.drawable.circle_green;
            description = ctx.getString(R.string.state_green);
        }

        PendingIntent tapIntent = broadcast(ctx, 0, ACTION_TOGGLE);
        for (int id : ids) {
            RemoteViews views = new RemoteViews(ctx.getPackageName(), R.layout.widget_circle);
            views.setImageViewResource(R.id.circle, circle);
            views.setTextViewText(R.id.minutes, yellow ? String.valueOf(minutes) : "");
            views.setContentDescription(R.id.widget_root, description);
            views.setOnClickPendingIntent(R.id.widget_root, tapIntent);
            mgr.updateAppWidget(id, views);
        }

        if (ids.length == 0) {
            cancelAlarm(ctx);
        } else if (yellow) {
            // Nächster Minutenwechsel; der letzte davon ist der Wechsel auf Grün.
            long nextTick = tappedAt + YELLOW_MS - (minutes - 1) * MINUTE_MS;
            scheduleTick(ctx, Math.min(nextTick, nextResetBoundary(now)));
        } else {
            scheduleReset(ctx, now);
        }
    }

    private static PendingIntent broadcast(Context ctx, int requestCode, String action) {
        Intent i = new Intent(ctx, CircleWidgetProvider.class)
                .setAction(action)
                .addFlags(Intent.FLAG_RECEIVER_FOREGROUND);
        return PendingIntent.getBroadcast(ctx, requestCode, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** Es gibt immer nur einen Alarm: ein neu geplanter ersetzt den vorherigen. */
    private static PendingIntent alarmIntent(Context ctx) {
        return broadcast(ctx, 1, ACTION_ALARM);
    }

    /**
     * Genauer Alarm für den Countdown. Ohne WAKEUP: Im Ruhezustand wird das Handy nicht
     * geweckt, der Alarm kommt dann beim nächsten Aufwachen.
     */
    private static void scheduleTick(Context ctx, long at) {
        AlarmManager am = ctx.getSystemService(AlarmManager.class);
        if (am == null) return;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()) {
            am.setExact(AlarmManager.RTC, at, alarmIntent(ctx));
        } else {
            am.set(AlarmManager.RTC, at, alarmIntent(ctx));
        }
    }

    /**
     * Ungenauer Alarm für 4 Uhr. Er muss nicht minutengenau sein, denn die Farbe wird
     * ohnehin aus der Uhrzeit berechnet; der Alarm sorgt nur dafür, dass das Widget bei
     * eingeschaltetem Handy bald nach 4 Uhr neu gezeichnet wird.
     */
    private static void scheduleReset(Context ctx, long now) {
        AlarmManager am = ctx.getSystemService(AlarmManager.class);
        if (am == null) return;
        long at = nextResetBoundary(now) + 1000L;
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarmIntent(ctx));
    }

    private static void cancelAlarm(Context ctx) {
        AlarmManager am = ctx.getSystemService(AlarmManager.class);
        if (am != null) am.cancel(alarmIntent(ctx));
    }
}
