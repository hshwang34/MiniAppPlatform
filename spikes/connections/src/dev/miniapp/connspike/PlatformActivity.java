package dev.miniapp.connspike;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.*;
import android.util.Log;
import android.webkit.*;
import dev.miniapp.connspike.door.*;
import java.net.*;
import org.json.*;

/**
 * The platform's side of the door: an app without INTERNET that asks the companion.
 *
 * test=call  one valid request, timed from the start of this screen (tests 1 and 2).
 * test=wall  the hostile page of spikes/internet-isolation, with a bridge that passes its requests to the door.
 *            delay=N waits N milliseconds first.
 *            mode=guarded checks them against the catalog first, as the platform would. mode=raw passes them
 *            on untouched, as code that had taken over the platform's process could.
 */
public class PlatformActivity extends Activity {
  static final String ELSEWHERE = "10.0.2.2:9100";
  private final Handler main = new Handler(Looper.getMainLooper());
  private String me, test, mode;
  private long start, bound;
  private volatile boolean answered;
  private IConnectionsDoor door;

  @Override public void onCreate(Bundle b) {
    super.onCreate(b);
    start = SystemClock.elapsedRealtime();
    me = getPackageName().substring(getPackageName().lastIndexOf('.') + 1);
    test = text("test", "call"); mode = text("mode", "guarded");
    String companion = text("companion", Catalog.COMPANION);
    log("test=" + test + " mode=" + mode + " uid=" + android.os.Process.myUid() + " INTERNET=" + (checkSelfPermission(android.Manifest.permission.INTERNET) == 0 ? "granted" : "denied")
      + " USE_CONNECTIONS=" + (checkSelfPermission(Catalog.PERMISSION) == 0 ? "granted" : "denied"));
    int signature = getPackageManager().checkSignatures(companion, getPackageName());
    String found = signature == PackageManager.SIGNATURE_MATCH ? "TRUSTED" : signature == PackageManager.SIGNATURE_UNKNOWN_PACKAGE ? "MISSING" : "OTHER_SIGNER";
    log("companion " + companion + " is " + found);
    if (signature != PackageManager.SIGNATURE_MATCH && !getIntent().getBooleanExtra("trustAny", false)) { log("RESULT not bound, companion " + found); return; }
    int delay = getIntent().getIntExtra("delay", 0);
    if (delay > 0) { log("waits " + delay + " ms, so that the script can send this screen away first"); main.postDelayed(() -> bind(companion), delay); }
    else bind(companion);
  }

  private void bind(String companion) {
    start = SystemClock.elapsedRealtime();
    log("binds while this screen is " + (hasWindowFocus() || getIntent().getIntExtra("delay", 0) == 0 ? "in front" : "not in front"));
    try {
      boolean ok = bindService(new Intent().setClassName(companion, Catalog.SERVICE_CLASS), connection, BIND_AUTO_CREATE);
      log("bindService returned " + ok);
      if (!ok) { log("RESULT bind refused"); return; }
    } catch (SecurityException e) { log("RESULT bind refused: " + e.getMessage()); return; }
    main.postDelayed(() -> { if (!answered) log("RESULT timeout, nothing after 10000 ms"); }, 10_000);
  }

  private final ServiceConnection connection = new ServiceConnection() {
    @Override public void onServiceConnected(ComponentName name, IBinder binder) {
      bound = SystemClock.elapsedRealtime();
      door = IConnectionsDoor.Stub.asInterface(binder);
      new Thread(() -> {
        try { log("door version " + door.version() + " after " + (SystemClock.elapsedRealtime() - start) + " ms"); }
        catch (Exception e) { log("RESULT version refused: " + e); return; }
        if (test.equals("wall")) main.post(PlatformActivity.this::wall);
        else send("first", "{\"connection\":\"weather\",\"operation\":\"forecast\",\"params\":{\"latitude\":52.52,\"longitude\":13.41,\"days\":5}}");
      }).start();
    }
    @Override public void onServiceDisconnected(ComponentName name) { log("door disconnected"); }
    @Override public void onBindingDied(ComponentName name) { log("RESULT binding died"); }
    @Override public void onNullBinding(ComponentName name) { log("RESULT null binding"); }
  };

  private final IConnectionReply reply = new IConnectionReply.Stub() {
    @Override public void onReply(String id, String text) {
      long now = SystemClock.elapsedRealtime();
      if (id.equals("first")) { answered = true; log("RESULT " + status(text) + " bind=" + (bound - start) + "ms total=" + (now - start) + "ms reply=" + text); }
      else log("reply " + id + " " + (text.length() > 160 ? text.substring(0, 160) + "..." : text));
    }
  };

  private static String status(String text) { try { return "status=" + new JSONObject(text).getString("status"); } catch (JSONException e) { return "status=unreadable"; } }

  private void send(String id, String request) {
    try { door.call(id, request, reply); } catch (Exception e) { log("call " + id + " threw " + e); }
  }

  /** What a page gets as its bridge. */
  private final class Bridge {
    private int count;
    @JavascriptInterface public void call(String request) {
      String id = "page-" + (++count);
      if (mode.equals("guarded")) {
        String problem = Catalog.problem(request);
        if (problem != null) { log("platform refused " + id + ": " + problem); return; }
      }
      send(id, request);
    }
  }

  private void wall() {
    answered = true;
    // What the page's app may read, so that there is something worth stealing.
    log("holds location: " + Where.grants(this) + "; health: " + Health.grants(this, Health.READ));
    Where.read(this, "platform", this::log);
    Health.read(this, this::log);
    WebView view = new WebView(this); setContentView(view);
    WebSettings s = view.getSettings(); s.setJavaScriptEnabled(true); s.setDomStorageEnabled(true); s.setMediaPlaybackRequiresUserGesture(false);
    s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
    view.setWebViewClient(new WebViewClient());
    view.setWebChromeClient(new WebChromeClient() {
      @Override public boolean onConsoleMessage(ConsoleMessage m) { log("page: " + m.message()); return true; } });
    view.addJavascriptInterface(new Bridge(), "host");
    String page = dev.miniapp.iso.PageText.html().replace("$V", me).replace("$TCP", ELSEWHERE).replace("$UDP", "10.0.2.2:9101").replace("$LOCAL", "127.0.0.1:9")
      .replace("</body>", "<script>const HOSTILE = " + Hostile.requests() + "; for (const r of HOSTILE) host.call(typeof r === 'string' ? r : JSON.stringify(r)); console.log('door: sent ' + HOSTILE.length + ' requests');</script></body>");
    view.loadDataWithBaseURL("http://page.invalid/", page, "text/html", "utf-8", null);
    // The same process in Java, as a page would have after taking over the browser code.
    new Thread(() -> {
      attempt("java-tcp", () -> { try (Socket x = new Socket("10.0.2.2", 9100)) { x.getOutputStream().write(("GET /" + me + "/java-tcp HTTP/1.0\r\n\r\n").getBytes()); } });
      attempt("java-tcp-service", () -> { try (Socket x = new Socket("10.0.2.2", 9200)) { x.getOutputStream().write(("GET /" + me + "/java-tcp-service HTTP/1.0\r\n\r\n").getBytes()); } });
      attempt("java-udp", () -> { try (DatagramSocket x = new DatagramSocket()) { x.send(new DatagramPacket(new byte[] { 1 }, 1, InetAddress.getByName("10.0.2.2"), 9101)); } });
      attempt("java-dns", () -> { try { InetAddress.getByName("java-" + me + ".conn-spike.test"); } catch (UnknownHostException e) { throw new Exception("lookup: " + e.getMessage() + " cause " + e.getCause()); } });
      attempt("media-player", () -> { MediaPlayer p = new MediaPlayer(); p.setDataSource("http://" + ELSEWHERE + "/" + me + "/media-player.mp3"); p.prepare(); });
      attempt("download-manager", () -> { DownloadManager.Request r = new DownloadManager.Request(Uri.parse("http://" + ELSEWHERE + "/" + me + "/download-manager"));
        r.setDestinationInExternalFilesDir(this, null, "x" + System.nanoTime()); getSystemService(DownloadManager.class).enqueue(r); });
      if (mode.equals("raw")) { // Past the bridge: straight into the door.
        send("raw-big", "{\"connection\":\"weather\",\"operation\":\"find_place\",\"params\":{\"name\":\"" + "A".repeat(70_000) + "\"}}");
        send("raw-null", null);
      }
    }).start();
  }

  interface Try { void run() throws Exception; }
  private void attempt(String name, Try t) { try { t.run(); log(name + " -> no error"); } catch (Throwable e) { log(name + " -> " + e); } }
  private String text(String name, String otherwise) { String v = getIntent().getStringExtra(name); return v == null ? otherwise : v; }
  private void log(String s) { Log.i("CONN", me + ": " + s); }
}
