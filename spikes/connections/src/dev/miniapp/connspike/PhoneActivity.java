package dev.miniapp.connspike;

import android.app.Activity;
import android.net.Uri;
import android.os.*;
import android.util.Log;
import android.webkit.*;
import android.widget.LinearLayout;
import androidx.webkit.WebViewCompat;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Test 3, second part: can a page reach the phone through the browser's own features, while its app holds location
 * and health access?
 *
 * rules=product  the page runs as the product's MiniAppPage runs one: the same settings, the same refusals, and the
 *                headers and start script read from the product's PageGuard.kt.
 * rules=stricter the same, and a try at closing what the product's rules let through: motion sensors switched off in
 *                the Permissions-Policy header, and the battery and network-kind objects removed by a start script.
 * rules=off      control: every setting open and every request granted, to show that the page's attempts work.
 */
public class PhoneActivity extends Activity {
  static final String ORIGIN = "https://phone.invalid";
  private boolean product, stricter;
  static final String MORE_POLICY = ", accelerometer=(), gyroscope=(), magnetometer=(), ambient-light-sensor=()";
  static final String MORE_SCRIPT = "for (const n of ['getBattery', 'connection']) Object.defineProperty(Navigator.prototype, n, { value: undefined, writable: false, configurable: false });";
  private LinearLayout root;

  @Override public void onCreate(Bundle b) {
    super.onCreate(b);
    product = !"off".equals(getIntent().getStringExtra("rules"));
    stricter = "stricter".equals(getIntent().getStringExtra("rules"));
    log("rules=" + getIntent().getStringExtra("rules") + "; this app holds location: " + Where.grants(this) + "; health: " + Health.grants(this, Health.READ)
      + "; camera=" + (checkSelfPermission(android.Manifest.permission.CAMERA) == 0) + " microphone=" + (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == 0));
    root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); setContentView(root);
    WebView view = page();
    root.addView(view, new LinearLayout.LayoutParams(-1, 0, 1));
    view.loadUrl(ORIGIN + "/index.html");
  }

  private WebView page() {
    WebView view = new WebView(this);
    WebSettings s = view.getSettings();
    s.setJavaScriptEnabled(true);
    if (product) { // As in MiniAppPage.
      s.setBlockNetworkLoads(true); s.setAllowFileAccess(false); s.setAllowContentAccess(false); s.setDomStorageEnabled(false);
      s.setJavaScriptCanOpenWindowsAutomatically(false); s.setSupportMultipleWindows(false); s.setGeolocationEnabled(false);
      s.setCacheMode(WebSettings.LOAD_NO_CACHE); s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
      WebViewCompat.addDocumentStartJavaScript(view, ProductRules.START_SCRIPT, Set.of(ORIGIN));
      if (stricter) WebViewCompat.addDocumentStartJavaScript(view, MORE_SCRIPT, Set.of(ORIGIN));
    } else {
      s.setGeolocationEnabled(true); s.setSupportMultipleWindows(true); s.setJavaScriptCanOpenWindowsAutomatically(true); s.setMediaPlaybackRequiresUserGesture(false); s.setDomStorageEnabled(true);
    }
    view.setDownloadListener((url, agent, disposition, type, length) -> log("PLATFORM WAS ASKED to download " + url));
    view.setWebViewClient(new WebViewClient() {
      @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest request) {
        String path = request.getUrl().getPath(), body = HostilePhone.FILES.get(path);
        boolean allowed = body != null && "GET".equals(request.getMethod()) && (!product || !request.isForMainFrame() || "/index.html".equals(path));
        Map<String, String> headers = product ? new HashMap<>(ProductRules.HEADERS) : Map.of("Cache-Control", "no-store");
        if (stricter) headers.put("Permissions-Policy", headers.get("Permissions-Policy") + MORE_POLICY);
        return new WebResourceResponse(path != null && path.endsWith(".js") ? "text/javascript" : "text/html", "utf-8", allowed ? 200 : 403, allowed ? "OK" : "Blocked", headers,
          new ByteArrayInputStream((allowed ? body : "").getBytes(StandardCharsets.UTF_8)));
      }
      @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest request) { if (product) log("platform refused a navigation to " + request.getUrl()); return product; }
    });
    view.setWebChromeClient(new WebChromeClient() {
      @Override public boolean onConsoleMessage(ConsoleMessage m) { log("page: " + m.message()); return true; }
      @Override public void onPermissionRequest(PermissionRequest request) {
        log("PLATFORM WAS ASKED for " + Arrays.toString(request.getResources()) + (product ? ", refused" : ", granted"));
        if (product) request.deny(); else request.grant(request.getResources());
      }
      @Override public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback callback) {
        log("PLATFORM WAS ASKED for the position" + (product ? ", refused" : ", granted")); callback.invoke(origin, !product, false);
      }
      @Override public boolean onCreateWindow(WebView v, boolean dialog, boolean byTap, Message result) {
        log("PLATFORM WAS ASKED for a new window" + (product ? ", refused" : ", opened"));
        if (product) return false;
        WebView second = page(); root.addView(second, new LinearLayout.LayoutParams(-1, 0, 1));
        ((WebView.WebViewTransport) result.obj).setWebView(second); result.sendToTarget(); return true;
      }
      @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> callback, FileChooserParams params) {
        log("PLATFORM WAS ASKED for a file chooser, none shown"); callback.onReceiveValue(null); return true;
      }
      @Override public boolean onJsAlert(WebView v, String url, String message, JsResult result) { log("PLATFORM WAS ASKED for a dialog, none shown"); result.cancel(); return true; }
    });
    return view;
  }

  private void log(String s) { Log.i("CONN", "phone: " + s); }
}
