package ua.volyn.svitlo;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class ReminderReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction())) {
            Alerts.cancelUnwatched(context);
            Alerts.cancelLegacyScheduleNotifications(context);
        }
        RefreshJob.install(context);
        Alerts.arm(context);
        OutageWidget.update(context);
    }
}
