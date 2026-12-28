package dev.miniapp.connspike;

import android.app.Activity;
import android.os.Bundle;

/**
 * act=set    --es id r1 --es app run-planner --es kind window|idle|plain --ei in 180 [--ez afterRestart false]
 * act=remove --es app run-planner [--ez cancel false]
 * act=list
 */
public class RemindActivity extends Activity {
  @Override public void onCreate(Bundle b) { super.onCreate(b); act(getIntent()); }
  @Override public void onNewIntent(android.content.Intent intent) { act(intent); }
  private void act(android.content.Intent i) {
    String act = i.getStringExtra("act");
    if ("set".equals(act)) {
      long at = System.currentTimeMillis() + i.getIntExtra("in", 180) * 1000L;
      String id = i.getStringExtra("id"), row = i.getStringExtra("app") + "|" + i.getStringExtra("kind") + "|" + at + "|" + i.getBooleanExtra("afterRestart", true);
      Remind.rows(this).edit().putString(id, row).commit();
      Remind.schedule(this, id, row);
      Remind.log("set " + id + " (" + i.getStringExtra("kind") + ") for " + Remind.clock(at));
    } else if ("remove".equals(act)) Remind.removeApp(this, i.getStringExtra("app"), i.getBooleanExtra("cancel", true));
    else Remind.log(act + ": reminders kept " + Remind.rows(this).getAll().keySet() + " notifications allowed=" + getSystemService(android.app.NotificationManager.class).areNotificationsEnabled());
  }
}
