package com.weekweeks.app.notification;

import android.app.AlarmManager;
import android.content.Context;
import android.content.Intent;
import com.weekweeks.app.ClassReminderReceiver;
import org.json.JSONArray;

/** Cancels pre-migration per-course alarms without affecting recurring personal events. */
public final class LegacyAlarms {
    private LegacyAlarms() { }

    public static void cancel(Context context, String encoded) {
        AlarmManager alarmManager = (AlarmManager)context.getSystemService(Context.ALARM_SERVICE);
        if (alarmManager == null || encoded == null) {
            return;
        }
        try {
            JSONArray codes = new JSONArray(encoded);
            for (int i = 0; i < codes.length(); i++) {
                android.app.PendingIntent pendingIntent = android.app.PendingIntent.getBroadcast(
                        context,
                        codes.optInt(i),
                        new Intent(context, ClassReminderReceiver.class),
                        android.app.PendingIntent.FLAG_NO_CREATE | android.app.PendingIntent.FLAG_IMMUTABLE
                );
                if (pendingIntent != null) {
                    alarmManager.cancel(pendingIntent);
                    pendingIntent.cancel();
                }
            }
        } catch (Exception ignored) {
            // Ignore corrupted reminder metadata; the next save will replace it.
        }
    }
}
