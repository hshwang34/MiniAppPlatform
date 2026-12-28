package dev.miniapp.connspike;

import android.app.Activity;
import android.os.*;
import android.util.Log;

/** Test 10. act=read asks for a position now. act=later asks eight seconds on, after the script has sent this screen away. */
public class WhereActivity extends Activity {
  @Override public void onCreate(Bundle b) {
    super.onCreate(b);
    String act = getIntent().getStringExtra("act"), label = getIntent().getStringExtra("label");
    log("act=" + act + " INTERNET=" + (checkSelfPermission(android.Manifest.permission.INTERNET) == 0 ? "granted" : "denied"));
    if ("later".equals(act)) new Handler(Looper.getMainLooper()).postDelayed(() -> Where.read(this, label + (hasWindowFocus() ? "(in front)" : "(not in front)"), this::log), 8000);
    else Where.read(this, label, this::log);
  }
  private void log(String s) { Log.i("CONN", "where: " + s); }
}
