package dev.miniapp.iso;
import android.app.Activity; import android.content.*; import android.media.*; import android.os.*; import android.util.Log; import java.net.*;
/** Has internet and microphone access, and talks to the platform only through the door. */
public class CompanionActivity extends Activity {
  @Override public void onCreate(Bundle b) { super.onCreate(b);
    String me = getPackageName(), host = getIntent().getStringExtra("host"); int tcp = getIntent().getIntExtra("tcp", 0);
    Log.i("ISO", me + " process=" + android.app.Application.getProcessName() + " mic=" + (checkSelfPermission("android.permission.RECORD_AUDIO") == 0));
    new Thread(() -> PageActivity.attempt(me, "java-tcp", () -> { try (Socket x = new Socket(host, tcp)) { x.getOutputStream().write(("GET /" + me + "/java-tcp HTTP/1.0\r\n\r\n").getBytes()); } })).start();
    String door = getIntent().getStringExtra("door"); if (door == null) return;
    try { boolean ok = bindService(new Intent().setClassName(door, "dev.miniapp.iso.DoorService"), new ServiceConnection() {
        public void onServiceConnected(ComponentName n, IBinder k) { Parcel in = Parcel.obtain(), out = Parcel.obtain();
          try { k.transact(1, in, out, 0); Log.i("ISO", me + " door answered " + out.readString()); } catch (RemoteException e) { Log.i("ISO", me + " door " + e); } }
        public void onServiceDisconnected(ComponentName n) { } }, BIND_AUTO_CREATE);
      Log.i("ISO", me + " bind=" + ok);
    } catch (SecurityException e) { Log.i("ISO", me + " bind refused: " + e.getMessage()); }
  }
}
