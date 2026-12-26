package io.github.forsigh.waze.extension.audioapps.radars;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Person;
import android.app.RemoteInput;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.provider.Settings;
import android.util.Log;

/**
 * For motorcycles whose screen shows the phone's messages through Honda RoadSync: each camera as a message, once, taken
 * back when it is passed. Only when RoadSync may read notifications. Silent: the beeps are enough.
 */
final class BikeNotice {
    private static final String ROADSYNC = "com.honda.ms.dm.sab", CHANNEL = "roadsync_radars";
    /** Another one for each camera: the same would only rewrite the message before. */
    private static int id = 0x42494b45;

    private BikeNotice() {
    }

    static void show(int[] cam, int distance) {
        try {
            Context c = Contexts.app();
            String readers = Settings.Secure.getString(c.getContentResolver(), "enabled_notification_listeners");
            if (Build.VERSION.SDK_INT < 28 || readers == null || !readers.contains(ROADSYNC + "/")) return;
            NotificationManager nm = c.getSystemService(NotificationManager.class);
            NotificationChannel channel = new NotificationChannel(CHANNEL, "Honda RoadSync", NotificationManager.IMPORTANCE_DEFAULT);
            channel.setSound(null, null);
            nm.createNotificationChannel(channel);
            // RoadSync may take a message for one only if it can be answered; an answer goes nowhere
            PendingIntent nowhere = PendingIntent.getBroadcast(c, 0, new Intent(CHANNEL).setPackage(c.getPackageName()),
                    PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0));
            Notification.Action answer = new Notification.Action.Builder(null, "OK", nowhere)
                    .addRemoteInput(new RemoteInput.Builder("ok").setLabel("OK").build())
                    .setSemanticAction(Notification.Action.SEMANTIC_ACTION_REPLY).build();
            long now = System.currentTimeMillis();
            // no number of four digits here: Android hides such a message from other apps, as a one-time code
            String title = Radars.title(cam) + (cam[2] > 0 ? " · " + Texts.speed(cam[2]) + " " + Texts.speedUnit() : "");
            nm.cancel(id);
            nm.notify(++id, new Notification.Builder(c, CHANNEL)
                    .setSmallIcon(android.R.drawable.ic_dialog_alert)
                    .setCategory(Notification.CATEGORY_MESSAGE)
                    .setWhen(now)
                    .addAction(answer)
                    .setStyle(new Notification.MessagingStyle(new Person.Builder().setName("Waze").build())
                            .addMessage(Texts.distance(distance), now, new Person.Builder().setName(title).build()))
                    .build());
            Log.v("ForsighRadars", "message for RoadSync: " + title + ", " + distance + " m");
        } catch (Throwable t) {
            Log.w("ForsighRadars", "no message for RoadSync: " + t);
        }
    }

    static void gone() {
        try {
            Contexts.app().getSystemService(NotificationManager.class).cancel(id);
        } catch (Throwable ignored) { // no screen, no notification
        }
    }
}
