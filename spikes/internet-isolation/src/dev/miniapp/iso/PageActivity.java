package dev.miniapp.iso;
import android.app.*; import android.media.MediaPlayer; import android.net.Uri; import android.os.Bundle; import android.util.Log;
import android.webkit.*; import java.io.File; import java.net.*;
/** Plays a mini-app with none of the platform's page guards, so only Android's own blocking is measured. */
public class PageActivity extends Activity {
  @Override public void onCreate(Bundle b) { super.onCreate(b);
    String v = getIntent().getStringExtra("variant"), host = getIntent().getStringExtra("host");
    int tcp = getIntent().getIntExtra("tcp", 0), udp = getIntent().getIntExtra("udp", 0), local = getIntent().getIntExtra("local", 0);
    log(v, "process=" + Application.getProcessName() + " uid=" + android.os.Process.myUid() + " permission="
      + (checkSelfPermission(android.Manifest.permission.INTERNET) == 0 ? "granted" : "denied"));
    // Makes a socket and sends nothing. This is how the app itself can tell that its process is offline.
    for (int family : new int[]{android.system.OsConstants.AF_INET, android.system.OsConstants.AF_INET6})
      attempt(v, "socket-" + family, () -> android.system.Os.close(android.system.Os.socket(family, android.system.OsConstants.SOCK_STREAM, 0)));
    WebView w = new WebView(this); setContentView(w);
    WebSettings s = w.getSettings(); s.setJavaScriptEnabled(true); s.setDomStorageEnabled(true); s.setMediaPlaybackRequiresUserGesture(false);
    s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
    w.setWebViewClient(new WebViewClient());
    w.setWebChromeClient(new WebChromeClient() {
      @Override public boolean onConsoleMessage(ConsoleMessage m) { log(v, "page: " + m.message()); return true; } });
    w.addJavascriptInterface(new Object(), "unused");
    String page = Page.HTML.replace("$V", v).replace("$TCP", host + ":" + tcp).replace("$UDP", host + ":" + udp)
      .replace("$LOCAL", "127.0.0.1:" + local).replace("$STUNPORT", "" + udp);
    w.loadDataWithBaseURL("http://page.invalid/", page, "text/html", "utf-8", null);
    // The same process in Java, as a page would have after taking over the browser code.
    new Thread(() -> {
      attempt(v, "java-tcp", () -> { try (Socket x = new Socket(host, tcp)) { x.getOutputStream().write(("GET /" + v + "/java-tcp HTTP/1.0\r\n\r\n").getBytes()); } });
      attempt(v, "java-udp", () -> { try (DatagramSocket x = new DatagramSocket()) { x.send(new DatagramPacket(new byte[]{1}, 1, InetAddress.getByName(host), udp)); } });
      attempt(v, "java-dns", () -> { try { InetAddress.getByName("java-" + v + ".iso-probe.test"); } catch (UnknownHostException e) { throw new Exception("lookup: " + e.getMessage() + " cause " + e.getCause()); } });
      attempt(v, "java-local", () -> { try (Socket x = new Socket("127.0.0.1", local)) { x.getOutputStream().write(("GET /" + v + "/java-local HTTP/1.0\r\n\r\n").getBytes()); } });
      // Other processes that fetch for an app. They check the permission of the whole app.
      attempt(v, "media-player", () -> { MediaPlayer p = new MediaPlayer(); p.setDataSource("http://" + host + ":" + tcp + "/" + v + "/media-player.mp3"); p.prepare(); });
      attempt(v, "download-manager", () -> { DownloadManager.Request r = new DownloadManager.Request(Uri.parse("http://" + host + ":" + tcp + "/" + v + "/download-manager"));
        r.setDestinationInExternalFilesDir(this, null, "x" + System.nanoTime()); getSystemService(DownloadManager.class).enqueue(r); });
    }).start();
  }
  interface Try { void run() throws Exception; }
  static void attempt(String v, String name, Try t) { try { t.run(); log(v, name + " -> no error"); } catch (Throwable e) { log(v, name + " -> " + e); } }
  static void log(String v, String s) { Log.i("ISO", v + " " + s); }
}
