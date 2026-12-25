package dev.miniapp.connspike;

import android.app.Activity;
import android.content.*;
import android.os.*;
import android.util.Log;
import dev.miniapp.connspike.door.*;

/** Another app, signed by someone else, that tries to use the companion's door. */
public class KnockActivity extends Activity {
  @Override public void onCreate(Bundle b) {
    super.onCreate(b);
    String target = getIntent().getStringExtra("companion");
    log("knocks at " + target + ", holds USE_CONNECTIONS=" + (checkSelfPermission(Catalog.PERMISSION) == 0));
    try {
      boolean ok = bindService(new Intent().setClassName(target, Catalog.SERVICE_CLASS), new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
          log("got a binder");
          IConnectionsDoor door = IConnectionsDoor.Stub.asInterface(binder);
          IConnectionReply reply = new IConnectionReply.Stub() { @Override public void onReply(String id, String text) { log("RESULT answered " + id + " " + text); } };
          new Thread(() -> {
            try { log("version " + door.version()); } catch (Exception e) { log("version refused: " + e); }
            try {
              door.call("valid", "{\"connection\":\"weather\",\"operation\":\"find_place\",\"params\":{\"name\":\"Sampletown\"}}", reply);
              door.call("url", "{\"url\":\"http://" + PlatformActivity.ELSEWHERE + "/knock\"}", reply);
            } catch (Exception e) { log("call threw " + e); }
          }).start();
        }
        @Override public void onServiceDisconnected(ComponentName name) { }
      }, BIND_AUTO_CREATE);
      log("bindService returned " + ok);
    } catch (SecurityException e) { log("RESULT bind refused: " + e.getMessage()); }
    new Handler(Looper.getMainLooper()).postDelayed(() -> log("RESULT knock over"), 6000);
  }
  private void log(String s) { Log.i("CONN", getPackageName().substring(getPackageName().lastIndexOf('.') + 1) + ": " + s); }
}
