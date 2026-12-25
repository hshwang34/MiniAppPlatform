package dev.miniapp.widgetpictures;

import android.annotation.SuppressLint;
import android.app.Presentation;
import android.app.Service;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.Process;
import android.os.RemoteException;
import android.os.SystemClock;
import android.util.Log;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;
import androidx.webkit.ProfileStore;
import androidx.webkit.WebViewCompat;
import java.io.ByteArrayInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/** Draws one widget at a time on a display nobody sees, and answers with a picture. It lives in a process of its own. */
public class Painter extends Service {
    static final String TAG = "LiveTiles";
    /** The width the widget has inside its app. Smaller tiles get the same picture with fewer pixels. */
    private static final float CSS_WIDTH = 380;
    private static final int STRIP = 16, TIME_LIMIT = 4000, LONGEST_LABEL = 200;
    private final Handler main = new Handler(Looper.getMainLooper());

    private int width, height;
    private boolean dark;
    private ImageReader reader;
    private VirtualDisplay display;
    private Presentation stage;
    private LinearLayout room;
    private WebView kept;
    private Job job;
    private int number;

    private final class Job {
        final Bundle in; final Messenger replyTo; final String app; final int mark; final long start = SystemClock.elapsedRealtime();
        WebView view; String label; Bitmap picture; long ready;
        Job(Bundle in, Messenger replyTo) {
            this.in = in; this.replyTo = replyTo; app = in.getString("app");
            int n = ++number; // Neighbors differ clearly, so a picture of the job before can't pass.
            mark = Color.rgb(32 + (n % 6) * 36, 32 + (n / 6 % 6) * 36, 32 + (n / 36 % 6) * 36);
        }
        final Runnable tooSlow = () -> fail("too slow");
    }

    @Override public void onCreate() { WebView.setDataDirectorySuffix("widgets"); Log.i(TAG, "painter process started"); }

    @Override public IBinder onBind(Intent intent) {
        return new Messenger(new Handler(Looper.getMainLooper(), m -> {
            Bundle in = m.getData();
            if (in.getString("pair") != null) pair(in.getString("pair").equals("own"));
            else paint(new Job(in, m.replyTo));
            return true;
        })).getBinder();
    }

    /** Nothing is left to draw. The process ends, and its memory with it. */
    @Override public boolean onUnbind(Intent intent) {
        Log.i(TAG, "painter process ends");
        if (kept != null) kept.destroy();
        clear();
        main.postDelayed(() -> Process.killProcess(Process.myPid()), 300);
        return false;
    }

    private void prepare(int w, boolean isDark) {
        if (stage != null && w == width && isDark == dark) return;
        clear();
        width = w; dark = isDark;
        int dpi = Math.round(160 * w / CSS_WIDTH);
        height = w + Math.round(STRIP * dpi / 160f);
        reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3);
        reader.setOnImageAvailableListener(this::look, main);
        // Private to this app: no permission is needed, and nothing else is ever shown on it.
        display = getSystemService(DisplayManager.class).createVirtualDisplay("widgets", width, height, dpi, reader.getSurface(), DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY);
        // The page's dark mode follows the theme.
        stage = new Presentation(this, display.getDisplay(), dark ? android.R.style.Theme_DeviceDefault_NoActionBar_Fullscreen : android.R.style.Theme_DeviceDefault_Light_NoActionBar_Fullscreen);
        room = new LinearLayout(stage.getContext());
        stage.setContentView(room);
        stage.show();
    }

    private void clear() {
        if (stage != null) { stage.dismiss(); display.release(); reader.close(); stage = null; kept = null; }
    }

    private void paint(Job next) {
        prepare(next.in.getInt("width"), next.in.getBoolean("dark"));
        job = next;
        main.postDelayed(next.tooSlow, TIME_LIMIT);
        boolean reuse = next.in.getBoolean("reuse");
        if (reuse && kept != null) next.view = kept;
        else {
            next.view = page(reuse ? "shared" : next.app + next.in.getInt("copy"));
            room.addView(next.view, new LinearLayout.LayoutParams(-1, -1));
            if (reuse) kept = next.view;
        }
        next.view.loadUrl("https://" + next.app + next.in.getInt("copy") + ".invalid/index.html");
    }

    @SuppressLint("SetJavaScriptEnabled")
    private WebView page(String profile) {
        WebView view = new WebView(stage.getContext());
        // Before anything else touches it. Each app's storage and, says Chromium, its process are its own.
        WebViewCompat.setProfile(view, ProfileStore.getInstance().getOrCreateProfile("w-" + profile).getName());
        view.getSettings().setJavaScriptEnabled(true);
        view.getSettings().setBlockNetworkLoads(true);
        view.setVerticalScrollBarEnabled(false);
        view.addJavascriptInterface(new Object() {
            @JavascriptInterface public void ready(String said) {
                // The page may say anything. A very long text would make the reply too large to send.
                String label = said == null ? "" : said.substring(0, Math.min(said.length(), LONGEST_LABEL));
                main.post(() -> { if (job != null && job.view == view) { job.label = label; job.ready = SystemClock.elapsedRealtime(); finish(); } });
            }
        }, "host");
        view.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest request) {
                Job now = job;
                if (now == null) return null;
                return answer(now, request.getUrl().getPath());
            }
            @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail detail) {
                Log.i(TAG, "page process gone crashed=" + detail.didCrash());
                if (job != null && job.view == v) fail("page ended");
                drop(v);
                return true;
            }
        });
        return view;
    }

    /** Runs on another thread. */
    private WebResourceResponse answer(Job now, String path) {
        try {
            String type = path.endsWith(".js") ? "text/javascript" : path.endsWith(".css") ? "text/css" : path.endsWith(".woff2") ? "font/woff2" : path.endsWith(".json") ? "application/json" : "text/html";
            InputStream body;
            if (path.equals("/state.json")) {
                var mark = String.format("#%06X", now.mark & 0xFFFFFF);
                body = text("{\"mark\":\"" + mark + "\",\"items\":" + now.in.getString("items") + "}");
            } else if (now.in.getBoolean("stuck") && path.equals("/index.html")) body = text("<script>for(;;){}</script>");
            else if (now.in.getBoolean("long") && path.equals("/index.html")) body = text("<body style='background:" + String.format("#%06X", now.mark & 0xFFFFFF) + "'><script>host.ready('x'.repeat(5000000))</script>");
            else if (now.in.getBoolean("die") && path.equals("/index.html")) { Process.killProcess(Process.myPid()); return null; }
            else body = getAssets().open("web/" + now.app + path);
            return new WebResourceResponse(type, "utf-8", body);
        } catch (IOException e) {
            return new WebResourceResponse("text/plain", "utf-8", 404, "Not found", Map.of(), text(""));
        }
    }

    private static InputStream text(String text) { return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)); }

    /** A new frame is on the hidden display. It counts only if the strip below the picture has this job's color. */
    private void look(ImageReader from) {
        try (Image image = from.acquireLatestImage()) {
            if (image == null || job == null || job.picture != null) return;
            var plane = image.getPlanes()[0];
            int at = (width + height) / 2 * plane.getRowStride() + width / 2 * plane.getPixelStride();
            var bytes = plane.getBuffer();
            for (int i = 0; i < 3; i++) if (Math.abs((bytes.get(at + i) & 255) - (job.mark >> (16 - 8 * i) & 255)) > 6) return;
            Bitmap all = Bitmap.createBitmap(plane.getRowStride() / plane.getPixelStride(), height, Bitmap.Config.ARGB_8888);
            all.copyPixelsFromBuffer(bytes);
            job.picture = Bitmap.createBitmap(all, 0, 0, width, width);
            finish();
        }
    }

    private void finish() {
        Job done = job;
        if (done.picture == null || done.label == null) return;
        long now = SystemClock.elapsedRealtime();
        Bundle out = new Bundle();
        out.putParcelable("picture", done.picture);
        out.putString("label", done.label);
        Log.i(TAG, "painted " + done.app + done.in.getInt("copy") + " ms=" + (now - done.start) + " page=" + (done.ready - done.start));
        String save = done.in.getString("save");
        if (save != null) compare(done, save);
        end(done, out);
    }

    private void fail(String why) {
        Job done = job;
        Bundle out = new Bundle();
        out.putString("failed", why);
        Log.i(TAG, "failed " + done.app + " " + why + " ms=" + (SystemClock.elapsedRealtime() - done.start));
        if (why.equals("too slow")) {
            // An endless loop outlives its page, so the process running it is ended.
            Log.i(TAG, "end asked " + done.view.getWebViewRenderProcess().terminate());
            if (done.view == kept) kept = null;
        }
        end(done, out);
    }

    private void end(Job done, Bundle out) {
        main.removeCallbacks(done.tooSlow);
        job = null;
        if (done.view != kept) {
            // Without this, the processes of finished pages pile up: about 60 were alive while drawing 100 tiles.
            if (done.in.getBoolean("end", true)) done.view.getWebViewRenderProcess().terminate();
            drop(done.view);
        }
        if (answer(done, out)) return;
        // The homepage waits for every answer, so it always gets one.
        Bundle failed = new Bundle();
        failed.putString("failed", "no answer");
        if (!answer(done, failed)) Process.killProcess(Process.myPid());
    }

    private static boolean answer(Job done, Bundle out) {
        Message reply = Message.obtain();
        reply.setData(out);
        try { done.replyTo.send(reply); return true; } catch (RemoteException e) { return false; }
    }

    private void drop(WebView view) {
        if (view.getParent() != null) { ((ViewGroup) view.getParent()).removeView(view); view.destroy(); }
        if (view == kept) kept = null;
    }

    /** Keeps this picture and one made the simple way, View.draw, to compare the two. */
    private void compare(Job done, String name) {
        long start = SystemClock.elapsedRealtime();
        Bitmap simple = Bitmap.createBitmap(width, width, Bitmap.Config.ARGB_8888);
        done.view.draw(new Canvas(simple));
        Log.i(TAG, "simple way ms=" + (SystemClock.elapsedRealtime() - start));
        for (var one : Map.of("display", done.picture, "simple", simple).entrySet()) {
            try (var file = new FileOutputStream(getExternalFilesDir(null) + "/" + name + "-" + one.getKey() + ".png")) {
                one.getValue().compress(Bitmap.CompressFormat.PNG, 100, file);
            } catch (IOException e) { Log.i(TAG, "not saved " + e); }
        }
    }

    /** Two pages at once. One gets stuck. Does the other go on? */
    private void pair(boolean own) {
        prepare(400, false);
        int[] ticks = new int[2];
        WebView[] pages = new WebView[2];
        for (int n = 0; n < 2; n++) {
            int which = n;
            pages[n] = page(own ? "pair" + n : "pair");
            pages[n].addJavascriptInterface(new Object() { @JavascriptInterface public void tick() { ticks[which]++; } }, "count");
            room.addView(pages[n], new LinearLayout.LayoutParams(0, -1, 1));
            pages[n].loadDataWithBaseURL("https://p" + n + ".invalid/", "<script>setInterval(()=>count.tick(),50)</script>", "text/html", "utf-8", null);
        }
        String kind = own ? "own profiles" : "one profile";
        main.postDelayed(() -> { Log.i(TAG, "pair " + kind + ", healthy: " + ticks[0] + " " + ticks[1]); pages[0].evaluateJavascript("for(;;){}", null); }, 2000);
        main.postDelayed(() -> { ticks[0] = ticks[1] = 0; }, 3000);
        main.postDelayed(() -> {
            Log.i(TAG, "pair " + kind + ", first is stuck: " + ticks[0] + " " + ticks[1]);
            pages[0].getWebViewRenderProcess().terminate();
        }, 5000);
        main.postDelayed(() -> { ticks[0] = ticks[1] = 0; }, 6000);
        main.postDelayed(() -> { Log.i(TAG, "pair " + kind + ", first was ended: " + ticks[0] + " " + ticks[1]); drop(pages[1]); Log.i(TAG, "pair done"); }, 8000);
    }
}
