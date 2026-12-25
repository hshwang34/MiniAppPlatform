package dev.miniapp.connspike;

import android.app.Activity;
import android.os.*;
import android.util.Log;
import java.util.Arrays;

/**
 * Test 9. act=seed and act=clear are for the app that writes made-up values. act=ask opens Health Connect's own
 * question, act=read reads, and act=later reads eight seconds on, after the script has sent this screen away.
 */
public class HealthActivity extends Activity {
  private String me;
  @Override public void onCreate(Bundle b) {
    super.onCreate(b);
    me = getPackageName().substring(getPackageName().lastIndexOf('.') + 1);
    String act = getIntent().getStringExtra("act");
    log("act=" + act + " INTERNET=" + (checkSelfPermission(android.Manifest.permission.INTERNET) == 0 ? "granted" : "denied") + " " + Health.grants(this, Health.READ));
    switch (act == null ? "read" : act) {
      case "seed" -> Health.seed(this, this::log);
      case "clear" -> Health.clear(this, this::log);
      case "ask" -> requestPermissions(Health.READ, 1);
      case "later" -> new Handler(Looper.getMainLooper()).postDelayed(() -> { log("reading while this screen is " + (hasWindowFocus() ? "in front" : "not in front")); Health.read(this, this::log); }, 8000);
      default -> Health.read(this, this::log);
    }
  }
  @Override public void onRequestPermissionsResult(int code, String[] names, int[] results) {
    log("RESULT asked " + names.length + " permissions, answers " + Arrays.toString(results) + " (0 is granted)");
    Health.read(this, this::log);
  }
  private void log(String s) { Log.i("CONN", me + ": " + s); }
}
