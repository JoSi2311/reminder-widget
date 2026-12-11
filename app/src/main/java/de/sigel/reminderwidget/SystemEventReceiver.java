package de.sigel.reminderwidget;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Nach Neustart, App-Update oder Zeitänderung: Zustand neu berechnen und Alarm neu planen. */
public class SystemEventReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        CircleState.refreshAll(context);
    }
}
