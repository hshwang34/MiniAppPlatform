package dev.miniapp.connspike;

import android.content.Context;
import android.webkit.*;
import androidx.webkit.*;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Set;

/** A page with the bridge the product uses: androidx.webkit's message listener under the name miniappHost. */
final class Pages {
  interface Receiver { void onMessage(String text, JavaScriptReplyProxy page); }

  static WebView open(Context context, String label, String html, Receiver receiver, java.util.function.Consumer<String> console) {
    String origin = "https://" + label + ".invalid";
    WebView view = new WebView(context);
    view.getSettings().setJavaScriptEnabled(true);
    view.setWebViewClient(new WebViewClient() {
      @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest request) {
        boolean index = "/index.html".equals(request.getUrl().getPath());
        if (request.isForMainFrame()) console.accept("(platform) the page is loaded" + (index ? "" : ": refused " + request.getUrl()));
        return new WebResourceResponse("text/html", "utf-8", index ? 200 : 403, index ? "OK" : "Blocked", java.util.Map.of("Cache-Control", "no-store"),
          new ByteArrayInputStream((index ? html : "").getBytes(StandardCharsets.UTF_8)));
      }
      @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest request) { console.accept("(platform) refused a navigation to " + request.getUrl()); return true; }
    });
    view.setWebChromeClient(new WebChromeClient() {
      @Override public boolean onConsoleMessage(ConsoleMessage m) { console.accept(m.message()); return true; }
      @Override public boolean onJsAlert(WebView v, String url, String message, JsResult result) { result.cancel(); return true; }
      @Override public boolean onJsConfirm(WebView v, String url, String message, JsResult result) { result.cancel(); return true; }
    });
    WebViewCompat.addWebMessageListener(view, "miniappHost", Set.of(origin), (v, message, source, mainFrame, page) -> {
      if (mainFrame && message.getData() != null) receiver.onMessage(message.getData(), page);
    });
    view.loadUrl(origin + "/index.html");
    return view;
  }
}
