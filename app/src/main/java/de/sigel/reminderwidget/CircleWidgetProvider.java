package de.sigel.reminderwidget;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;

public class CircleWidgetProvider extends AppWidgetProvider {

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (CircleState.ACTION_TOGGLE.equals(action)) {
            CircleState.toggle(context);
            CircleState.refreshAll(context);
        } else if (CircleState.ACTION_RESET_ALARM.equals(action)) {
            CircleState.refreshAll(context);
        } else {
            super.onReceive(context, intent);
        }
    }

    @Override
    public void onUpdate(Context context, AppWidgetManager mgr, int[] appWidgetIds) {
        CircleState.refreshAll(context);
    }

    @Override
    public void onDisabled(Context context) {
        CircleState.refreshAll(context); // keine Widgets mehr -> Alarm wird storniert
    }
}
