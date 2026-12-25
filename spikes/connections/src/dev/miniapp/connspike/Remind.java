package dev.miniapp.connspike;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.util.Log;
import java.text.SimpleDateFormat;
import java.util.*;

/**
 * Test 5. Reminders as brief 015 describes them: fixed words that the platform shows at a time, without exact alarms.
 * One row for each reminder is kept, as the platform's database would, and alarms are set again from the rows.
 *
 * A row is "app|kind|at|afterRestart". kind is how the alarm is set:
 *   window  setWindow with ten minutes, the shortest Android allows
 *   idle    setAndAllowWhileIdle, which may also fire while the phone sleeps deeply
 *   plain   set
 */
final class Remind {
  static final long WINDOW = 10 * 60_000;

  static SharedPreferences rows(Context c) { return c.getSharedPreferences("reminders", Context.MODE_PRIVATE); }

  static PendingIntent intent(Context c, String id) {
    return PendingIntent.getBroadcast(c, 0, new Intent(c, RemindReceiver.class).setAction("fire").setData(Uri.parse("reminder:" + id)), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
  }

  static void schedule(Context c, String id, String row) {
    String[] r = row.split("\\|");
    long at = Long.parseLong(r[2]);
    AlarmManager alarms = c.getSystemService(AlarmManager.class);
    switch (r[1]) {
      case "idle" -> alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent(c, id));
      case "plain" -> alarms.set(AlarmManager.RTC_WAKEUP, at, intent(c, id));
      default -> alarms.setWindow(AlarmManager.RTC_WAKEUP, at, WINDOW, intent(c, id));
    }
  }

  /** What removing a mini-app does. cancel=false leaves the alarm behind, as an interrupted removal would. */
  static void removeApp(Context c, String app, boolean cancel) {
    SharedPreferences.Editor edit = rows(c).edit();
    for (Map.Entry<String, ?> e : rows(c).getAll().entrySet()) if (((String) e.getValue()).startsWith(app + "|")) {
      if (cancel) c.getSystemService(AlarmManager.class).cancel(intent(c, e.getKey()));
      edit.remove(e.getKey());
    }
    edit.commit();
    c.getSystemService(NotificationManager.class).deleteNotificationChannel("app-" + app);
    log("removed app " + app + (cancel ? ", alarms cancelled" : ", alarms left behind"));
  }

  static String clock(long at) { return new SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(new Date(at)); }
  static void log(String s) { Log.i("CONN", "remind: " + s); }
}
