package dev.miniapp.connspike;

import android.app.Service;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.os.*;
import android.util.Log;
import dev.miniapp.connspike.door.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

/**
 * The companion's side of the door. It has internet. The address is built here from a fixed host, so nothing
 * in a request can choose where it goes.
 *
 * With the manifest value open=true every defense is off: no caller check, no value check, and a "url" in the
 * request is fetched as given. That build exists only to show that the tests can fail.
 */
public class ConnectionsService extends Service {
  /** Stands in for the one host of a service. 10.0.2.2 is the computer that runs the emulator. */
  static final String SERVICE = "http://10.0.2.2:9200";
  private final ExecutorService pool = Executors.newFixedThreadPool(4);
  private boolean open;

  @Override public void onCreate() {
    super.onCreate();
    try { open = getPackageManager().getApplicationInfo(getPackageName(), PackageManager.GET_META_DATA).metaData.getBoolean("open"); }
    catch (Exception e) { open = false; }
    log("service created, open=" + open + " process started " + (SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime()) + " ms ago");
  }

  @Override public IBinder onBind(Intent intent) { return door; }

  private boolean callerIsPlatform() {
    int uid = Binder.getCallingUid();
    PackageManager pm = getPackageManager();
    boolean ok = uid != android.os.Process.myUid() && pm.checkSignatures(uid, android.os.Process.myUid()) == PackageManager.SIGNATURE_MATCH
      && Arrays.equals(pm.getPackagesForUid(uid), new String[] { Catalog.PLATFORM });
    log("caller uid=" + uid + " " + Arrays.toString(pm.getPackagesForUid(uid)) + (ok ? " is the platform" : open ? " NOT the platform, let in (open)" : " REFUSED"));
    return ok || open;
  }

  private final IConnectionsDoor.Stub door = new IConnectionsDoor.Stub() {
    @Override public int version() {
      if (!callerIsPlatform()) throw new SecurityException("Not the platform.");
      return Catalog.VERSION;
    }
    @Override public void call(String id, String request, IConnectionReply reply) {
      if (!callerIsPlatform()) return;
      pool.execute(() -> { String answer = answer(request); try { reply.onReply(id, answer); } catch (RemoteException e) { log("caller gone"); } });
    }
    @Override public void cancel(String id) { }
  };

  private String answer(String request) {
    long start = SystemClock.elapsedRealtime();
    try {
      String address;
      if (open) address = openAddress(request);
      else {
        String problem = Catalog.problem(request);
        if (problem != null) { log("refused: " + problem); return status("failed"); }
        address = address(new JSONObject(request));
      }
      if (getSystemService(ConnectivityManager.class).getActiveNetwork() == null) { log("no network for this app"); return status("offline"); }
      JSONObject data = declaredOnly(new JSONObject(fetch(address)));
      log("fetched in " + (SystemClock.elapsedRealtime() - start) + " ms");
      return new JSONObject().put("status", "ok").put("data", data).toString();
    } catch (SocketTimeoutException e) { log("slow: " + e); return status("failed");
    } catch (ConnectException | UnknownHostException | NoRouteToHostException e) { log("offline: " + e); return status("offline");
    } catch (SocketException e) { log("offline: " + e); return status("offline");
    } catch (Exception e) { log("failed: " + e); return status("failed"); }
  }

  /** Only called after Catalog.problem said the request fits. */
  static String address(JSONObject r) throws JSONException {
    JSONObject p = r.getJSONObject("params");
    if (r.getString("operation").equals("find_place"))
      return SERVICE + "/v1/search?name=" + URLEncoder.encode(p.getString("name"), StandardCharsets.UTF_8) + "&count=5";
    return SERVICE + String.format(Locale.ROOT, "/v1/forecast?latitude=%.2f&longitude=%.2f&days=%d",
      p.getDouble("latitude"), p.getDouble("longitude"), p.getInt("days"));
  }

  /** The defenses switched off: whatever the request says. */
  private static String openAddress(String request) throws JSONException {
    JSONObject r = new JSONObject(request);
    if (r.has("url")) return r.getString("url");
    JSONObject p = r.optJSONObject("params");
    return SERVICE + "/v1/" + r.optString("operation") + "?name=" + (p == null ? "" : p.optString("name"));
  }

  private static String fetch(String address) throws IOException {
    HttpURLConnection c = (HttpURLConnection) new URL(address).openConnection(Proxy.NO_PROXY);
    c.setInstanceFollowRedirects(false); c.setConnectTimeout(4000); c.setReadTimeout(4000); c.setUseCaches(false);
    try {
      if (c.getResponseCode() != 200) throw new IOException("status " + c.getResponseCode());
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      try (InputStream in = c.getInputStream()) {
        byte[] buffer = new byte[8192];
        for (int n; (n = in.read(buffer)) > 0; ) { out.write(buffer, 0, n); if (out.size() > Catalog.MAX_CHARS) throw new IOException("too large"); }
      }
      return out.toString(StandardCharsets.UTF_8);
    } finally { c.disconnect(); }
  }

  /** Keeps the fields the catalog names and drops everything else the service sent. */
  private static JSONObject declaredOnly(JSONObject service) throws JSONException {
    JSONObject data = new JSONObject();
    JSONArray results = service.optJSONArray("results");
    if (results != null) {
      JSONArray places = new JSONArray();
      for (int i = 0; i < Math.min(5, results.length()); i++) {
        JSONObject from = results.getJSONObject(i), to = new JSONObject();
        for (String name : new String[] { "name", "admin1", "country" }) { String v = from.optString(name); to.put(name.equals("admin1") ? "region" : name, v.substring(0, Math.min(80, v.length()))); }
        to.put("latitude", from.getDouble("latitude")).put("longitude", from.getDouble("longitude"));
        places.put(to);
      }
      return data.put("places", places);
    }
    JSONObject daily = service.getJSONObject("daily");
    JSONArray days = new JSONArray();
    for (int i = 0; i < Math.min(7, daily.getJSONArray("time").length()); i++)
      days.put(new JSONObject().put("date", daily.getJSONArray("time").getString(i)).put("tempMin", daily.getJSONArray("temperature_2m_min").getDouble(i)));
    return data.put("days", days);
  }

  private static String status(String s) { return "{\"status\":\"" + s + "\"}"; }
  private void log(String s) { Log.i("CONN", getPackageName().substring(getPackageName().lastIndexOf('.') + 1) + ": " + s); }
}
