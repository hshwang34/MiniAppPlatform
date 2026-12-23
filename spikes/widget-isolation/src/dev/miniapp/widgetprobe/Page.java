package dev.miniapp.widgetprobe;

import android.annotation.SuppressLint;
import android.content.Context;
import android.util.Log;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebView;
import android.webkit.WebViewClient;

/** A small widget that counts, and says so in the log, so that a frozen one is easy to see. */
@SuppressLint("SetJavaScriptEnabled")
final class Page {
    static final String TAG = "WidgetProbe";
    final WebView view;

    Page(Context context, int n) {
        long start = System.nanoTime();
        view = new WebView(context);
        view.getSettings().setJavaScriptEnabled(true);
        view.setWebViewClient(new WebViewClient() {
            @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail detail) {
                Log.i(TAG, "w" + n + " gone crashed=" + detail.didCrash());
                return true;
            }
        });
        view.addJavascriptInterface(new Object() {
            boolean first = true;
            @JavascriptInterface public void tick(int count) {
                if (first) Log.i(TAG, "w" + n + " started ms=" + (System.nanoTime() - start) / 1_000_000);
                first = false;
                Log.i(TAG, "w" + n + " tick " + count);
            }
            @JavascriptInterface public void tapped() { Log.i(TAG, "w" + n + " tapped"); }
        }, "host");
        view.loadDataWithBaseURL("https://w" + n + ".invalid/", "<meta name=viewport content='width=device-width'>"
            + "<body style='font:24px sans-serif;background:#F7F8F8' onclick='host.tapped();this.style.background=\"#A9DFF6\"'>"
            + "Widget " + n + "<p id=c>0</p><script>let i=0;setInterval(()=>{c.textContent=++i;host.tick(i)},200)</script>",
            "text/html", "utf-8", null);
    }

    void act(String what) {
        if (what.equals("loop")) view.evaluateJavascript("for(;;){}", null);
        if (what.equals("end")) Log.i(TAG, "end asked " + view.getWebViewRenderProcess().terminate());
    }
}
