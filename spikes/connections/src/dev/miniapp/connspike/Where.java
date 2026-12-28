package dev.miniapp.connspike;

import android.content.Context;
import android.location.*;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import java.util.Locale;
import java.util.function.Consumer;

/** One position from Android's own location service. No Google Play services library is used. */
final class Where {
  static final String FINE = android.Manifest.permission.ACCESS_FINE_LOCATION, COARSE = android.Manifest.permission.ACCESS_COARSE_LOCATION;

  static String grants(Context c) {
    return "fine=" + (c.checkSelfPermission(FINE) == 0 ? "granted" : "denied") + " coarse=" + (c.checkSelfPermission(COARSE) == 0 ? "granted" : "denied");
  }

  /** Asks every provider once and says what each gave within 35 seconds. */
  static void read(Context c, String label, Consumer<String> say) {
    LocationManager m = c.getSystemService(LocationManager.class);
    say.accept(label + " " + grants(c) + " location switch=" + m.isLocationEnabled() + " providers on=" + m.getProviders(true));
    for (String provider : new String[] { LocationManager.FUSED_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER }) {
      boolean[] done = { false };
      CancellationSignal stop = new CancellationSignal();
      try {
        Location last = m.getLastKnownLocation(provider);
        say.accept(label + " " + provider + " last known: " + (last == null ? "none" : show(last) + ", " + (android.os.SystemClock.elapsedRealtimeNanos() - last.getElapsedRealtimeNanos()) / 1_000_000_000L + " s old"));
        m.getCurrentLocation(provider, stop, c.getMainExecutor(), location -> { if (done[0]) return; done[0] = true;
          say.accept("RESULT " + label + " " + provider + " " + (location == null ? "no position" : show(location))); });
        new Handler(Looper.getMainLooper()).postDelayed(() -> { if (!done[0]) { done[0] = true; stop.cancel(); say.accept("RESULT " + label + " " + provider + " nothing in 35 s"); } }, 35_000);
      } catch (SecurityException e) { say.accept("RESULT " + label + " " + provider + " refused: " + e.getMessage());
      } catch (IllegalArgumentException e) { say.accept("RESULT " + label + " " + provider + " no such provider"); }
    }
  }

  static String show(Location l) { return String.format(Locale.ROOT, "lat=%.5f lon=%.5f accuracy=%.0fm", l.getLatitude(), l.getLongitude(), l.getAccuracy()); }
}
