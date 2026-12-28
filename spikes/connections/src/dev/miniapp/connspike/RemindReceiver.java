package dev.miniapp.connspike;

import android.app.*;
import android.content.*;
import java.util.Map;

/** Shows a reminder when its alarm fires, and sets every alarm again after a restart. No mini-app code runs. */
public class RemindReceiver extends BroadcastReceiver {
  @Override public void onReceive(Context c, Intent intent) {
    if (!"fire".equals(intent.getAction())) {
      int count = 0;
      for (Map.Entry<String, ?> e : Remind.rows(c).getAll().entrySet()) if (((String) e.getValue()).endsWith("|true")) { Remind.schedule(c, e.getKey(), (String) e.getValue()); count++; }
      Remind.log("after " + intent.getAction() + ": set " + count + " alarms again, of " + Remind.rows(c).getAll().size() + " reminders");
      return;
    }
    String id = intent.getData().getSchemeSpecificPart(), row = Remind.rows(c).getString(id, null);
    if (row == null) { Remind.log("FIRED " + id + " at " + Remind.clock(System.currentTimeMillis()) + " but its app is gone: nothing is shown"); return; }
    String[] r = row.split("\\|");
    long late = System.currentTimeMillis() - Long.parseLong(r[2]);
    NotificationManager notes = c.getSystemService(NotificationManager.class);
    notes.createNotificationChannel(new NotificationChannel("app-" + r[0], r[0], NotificationManager.IMPORTANCE_DEFAULT));
    notes.notify(id, 1, new Notification.Builder(c, "app-" + r[0]).setSmallIcon(android.R.drawable.ic_popup_reminder).setContentTitle(r[0]).setContentText("Reminder " + id)
      .setContentIntent(PendingIntent.getActivity(c, 0, new Intent(c, RemindActivity.class).putExtra("act", "opened"), PendingIntent.FLAG_IMMUTABLE)).setAutoCancel(true).build());
    Remind.log("FIRED " + id + " (" + r[1] + ") " + late / 1000 + " s late, at " + Remind.clock(System.currentTimeMillis()) + ", shown=" + notes.areNotificationsEnabled()
      + " interactive=" + c.getSystemService(android.os.PowerManager.class).isInteractive() + " deep sleep=" + c.getSystemService(android.os.PowerManager.class).isDeviceIdleMode());
    Remind.rows(c).edit().remove(id).commit();
  }
}
