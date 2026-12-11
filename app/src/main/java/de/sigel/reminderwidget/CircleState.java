package de.sigel.reminderwidget;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.widget.RemoteViews;

import java.util.Calendar;

/**
 * Zustand und Darstellung des Kreises.
 *
 * Gespeichert wird nur der Zeitpunkt, zu dem auf Grün geschaltet wurde (0 = rot).
 * Ob der Kreis grün ist, wird bei jeder Anzeige neu berechnet: grün nur, wenn dieser
 * Zeitpunkt nach dem letzten 4:00-Uhr-Stichtag liegt. Damit ist der Reset auch dann
 * korrekt, wenn das Handy um 4 Uhr ausgeschaltet war – beim nächsten Einschalten bzw.
 * Neuzeichnen ist der Kreis automatisch rot.
 */
final class CircleState {

    static final String ACTION_TOGGLE = "de.sigel.reminderwidget.TOGGLE";
    static final String ACTION_RESET_ALARM = "de.sigel.reminderwidget.RESET_ALARM";

    private static final int RESET_HOUR = 4;
    private static final String PREFS = "circle";
    private static final String KEY_GREEN_SINCE = "green_since";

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

    static boolean isGreen(Context ctx) {
        long now = System.currentTimeMillis();
        long greenSince = prefs(ctx).getLong(KEY_GREEN_SINCE, 0L);
        // greenSince > now: Uhr wurde zurückgestellt -> sicherheitshalber rot.
        return greenSince > 0 && greenSince >= lastResetBoundary(now) && greenSince <= now;
    }

    static void toggle(Context ctx) {
        boolean green = isGreen(ctx);
        prefs(ctx).edit()
                .putLong(KEY_GREEN_SINCE, green ? 0L : System.currentTimeMillis())
                .apply();
    }

    /** Zeichnet alle Widgets neu und plant den nächsten 4-Uhr-Reset. */
    static void refreshAll(Context ctx) {
        AppWidgetManager mgr = AppWidgetManager.getInstance(ctx);
        int[] ids = mgr.getAppWidgetIds(new ComponentName(ctx, CircleWidgetProvider.class));
        render(ctx, mgr, ids);
    }

    static void render(Context ctx, AppWidgetManager mgr, int[] ids) {
        boolean green = isGreen(ctx);
        if (!green) {
            // Abgelaufenen Zeitstempel aufräumen.
            prefs(ctx).edit().putLong(KEY_GREEN_SINCE, 0L).apply();
        }

        Intent toggle = new Intent(ctx, CircleWidgetProvider.class).setAction(ACTION_TOGGLE);
        PendingIntent tapIntent = PendingIntent.getBroadcast(ctx, 0, toggle,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        for (int id : ids) {
            RemoteViews views = new RemoteViews(ctx.getPackageName(), R.layout.widget_circle);
            views.setImageViewResource(R.id.circle,
                    green ? R.drawable.circle_green : R.drawable.circle_red);
            views.setContentDescription(R.id.circle,
                    ctx.getString(green ? R.string.state_green : R.string.state_red));
            views.setOnClickPendingIntent(R.id.circle, tapIntent);
            mgr.updateAppWidget(id, views);
        }

        if (ids.length > 0) {
            scheduleReset(ctx);
        } else {
            cancelReset(ctx);
        }
    }

    private static PendingIntent resetIntent(Context ctx) {
        Intent i = new Intent(ctx, CircleWidgetProvider.class).setAction(ACTION_RESET_ALARM);
        return PendingIntent.getBroadcast(ctx, 1, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /**
     * Ungenauer Alarm (keine Sonderberechtigung nötig). Er muss nicht minutengenau sein,
     * denn die Farbe wird ohnehin aus der Uhrzeit berechnet; der Alarm sorgt nur dafür,
     * dass das Widget bei eingeschaltetem Handy bald nach 4 Uhr neu gezeichnet wird.
     */
    private static void scheduleReset(Context ctx) {
        AlarmManager am = ctx.getSystemService(AlarmManager.class);
        if (am == null) return;
        long at = nextResetBoundary(System.currentTimeMillis()) + 1000L;
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, resetIntent(ctx));
    }

    private static void cancelReset(Context ctx) {
        AlarmManager am = ctx.getSystemService(AlarmManager.class);
        if (am != null) am.cancel(resetIntent(ctx));
    }
}
