package dev.miniapp.iso;
import android.app.Service; import android.content.Intent; import android.os.*; import android.util.Log;
/** Stands in for the gateway's door. Android checks the signature permission before anyone gets this binder. */
public class DoorService extends Service {
  @Override public IBinder onBind(Intent i) { return new Binder() {
    @Override protected boolean onTransact(int code, Parcel in, Parcel out, int flags) {
      int uid = Binder.getCallingUid();
      boolean same = getPackageManager().checkSignatures(uid, android.os.Process.myUid()) == android.content.pm.PackageManager.SIGNATURE_MATCH;
      Log.i("ISO", "door called by uid=" + uid + " same signature=" + same); out.writeString(same ? "hello" : "refused"); return true; } }; }
}
