package dev.miniapp.connspike;

import android.app.Activity;
import android.os.*;
import android.util.Log;
import android.webkit.WebView;
import androidx.webkit.JavaScriptReplyProxy;
import java.util.concurrent.*;
import org.json.*;

/**
 * Test 8: late answers beside a queue of records calls.
 *
 * Records calls wait in a copy of the product's Inbox (256 messages, handled one at a time and in order, 5 ms each).
 * A connection call is answered later by its id, and at most four may wait.
 *
 * mode=late      the plan.
 * mode=inline    control: connection calls are handled in the queue like records calls.
 * mode=overflow  control: 300 records calls at once, more than the Inbox holds.
 * mode=reload    the page reloads itself while an answer is on its way (after history.pushState, because the product
 *                refuses a plain reload as a navigation: mode=reload-plain shows that). mode=reload-platform has the
 *                platform reload it. via=request sends a late answer to the page
 *                object that came with its request. via=latest sends it to whichever page object wrote last, as the
 *                product does today for its own notices.
 * mode=swap      the page is closed and another app's page opened while an answer is on its way.
 */
public class QueueActivity extends Activity {
  static final int MAX_MESSAGES = 256, MAX_WAITING = 4;
  private final Handler main = new Handler(Looper.getMainLooper());
  private final ScheduledExecutorService later = Executors.newSingleThreadScheduledExecutor();
  private final BlockingQueue<Object[]> inbox = new ArrayBlockingQueue<>(MAX_MESSAGES);
  private String mode, via;
  private WebView view;
  private volatile boolean stopped;
  private volatile JavaScriptReplyProxy latest;
  private int waiting, sequence;

  @Override public void onCreate(Bundle b) {
    super.onCreate(b);
    mode = getIntent().getStringExtra("mode"); via = getIntent().getStringExtra("via"); if (via == null) via = "request";
    log("mode=" + mode + " via=" + via);
    view = Pages.open(this, "queue", PAGE.replace("$MODE", mode), this::receive, m -> log("page: " + m));
    setContentView(view);
    Thread worker = new Thread(() -> { try { while (true) { Object[] m = inbox.take(); handle((String) m[0], (JavaScriptReplyProxy) m[1]); } } catch (InterruptedException e) { } });
    worker.setDaemon(true); worker.start();
    if (mode.equals("reload-platform")) main.postDelayed(() -> { log("the platform reloads the page"); view.reload(); }, 600);
    if (mode.equals("swap")) main.postDelayed(() -> {
      log("closing the first page and opening another app's");
      view.destroy();
      view = Pages.open(this, "other", PAGE.replace("$MODE", "bystander"), (text, page) -> log("the other app's page wrote: " + text), m -> log("other page: " + m));
      setContentView(view);
    }, 1000);
  }

  /** On the main thread, as the product's listener is. */
  private void receive(String text, JavaScriptReplyProxy page) {
    if (stopped) return;
    latest = page;
    if (!inbox.offer(new Object[] { text, page })) { stopped = true; log("RESULT page stopped: too many requests waiting (" + MAX_MESSAGES + ")"); view.loadUrl("about:blank"); }
  }

  private void handle(String text, JavaScriptReplyProxy page) throws InterruptedException {
    try {
      JSONObject m = new JSONObject(text);
      Object id = m.get("id");
      JSONObject params = m.optJSONObject("params");
      if (m.getString("method").equals("records/create")) {
        Thread.sleep(5);
        send(page, new JSONObject().put("id", id).put("result", new JSONObject().put("seq", ++sequence)));
      } else if (mode.equals("inline")) {
        Thread.sleep(params.getLong("delay"));
        send(page, new JSONObject().put("id", id).put("result", new JSONObject().put("echo", params.getString("nonce"))));
      } else {
        synchronized (this) {
          if (waiting >= MAX_WAITING) { send(page, new JSONObject().put("id", id).put("error", new JSONObject().put("code", -32000).put("data", new JSONObject().put("reason", "LIMIT_REACHED")))); return; }
          waiting++;
        }
        later.schedule(() -> { synchronized (this) { waiting--; }
          try { send(via.equals("latest") ? latest : page, new JSONObject().put("id", id).put("result", new JSONObject().put("echo", params.getString("nonce")))); } catch (JSONException e) { }
        }, params.getLong("delay"), TimeUnit.MILLISECONDS);
      }
    } catch (JSONException e) { log("unreadable: " + e); }
  }

  private void send(JavaScriptReplyProxy page, JSONObject message) {
    main.post(() -> { try { page.postMessage(message.toString()); } catch (Throwable e) { log("could not answer " + message.opt("id") + ": " + e); } });
  }

  private void log(String s) { Log.i("CONN", "queue: " + s); }

  static final String PAGE = """
<!doctype html><meta charset=utf-8><body><script>
const MODE = '$MODE', t0 = performance.now(), now = () => Math.round(performance.now() - t0);
let ticks = 0; setInterval(() => ticks++, 50);
let n = 0; const send = (method, params) => { const id = ++n; miniappHost.postMessage(JSON.stringify({ jsonrpc: '2.0', id, method, params })); return id; };
const got = [], asked = {};
miniappHost.onmessage = (e) => { const m = JSON.parse(e.data); got.push({ id: m.id, at: now(), echo: m.result && m.result.echo, seq: m.result && m.result.seq, refused: m.error && m.error.data.reason }); };
const connect = (delay, nonce) => { asked[send('connections/call', { delay, nonce })] = nonce; };
if (MODE === 'bystander') {
  setTimeout(() => console.log('RESULT the other app got ' + got.length + ' messages ' + JSON.stringify(got)), 5000);
} else if (MODE.startsWith('reload') || MODE === 'swap') {
  const first = window.name === '';
  if (first) { window.name = 'second'; connect(3000, 'for-the-old-page'); console.log('old page asked with id 1'); if (MODE === 'reload-plain') setTimeout(() => location.reload(), 500);
    if (MODE === 'reload') setTimeout(() => { history.pushState(null, '', '/index.html?again'); location.reload(); }, 500); }
  else { connect(5000, 'for-the-new-page'); console.log('new page asked with id 1');
    setTimeout(() => { const wrong = got.filter((g) => g.echo !== 'for-the-new-page');
      console.log('RESULT new page got ' + got.length + ' answers ' + JSON.stringify(got) + (wrong.length ? ' WRONG PAGE: an answer for the old page arrived' : ' and none for the old page')); }, 7000); }
} else {
  const records = [];
  for (const d of [3000, 1500, 4500, 500]) connect(d, 'n' + d);
  const fifth = send('connections/call', { delay: 100, nonce: 'fifth' });
  for (let i = 0; i < (MODE === 'overflow' ? 300 : 200); i++) records.push(send('records/create', { i }));
  const report = () => {
    const rec = got.filter((g) => g.seq !== undefined), conn = got.filter((g) => g.echo !== undefined);
    const inOrder = rec.every((g, i) => g.id === records[i] && g.seq === i + 1);
    const matched = conn.filter((g) => asked[g.id] === g.echo).length;
    console.log('RESULT records answered ' + rec.length + '/200, in order=' + inOrder + ', last at ' + (rec.length ? rec[rec.length - 1].at : '-') + ' ms; connection answers ' + conn.length
      + '/4, matched by id ' + matched + ', at ' + conn.map((g) => g.echo + '@' + g.at).join(' ') + ' ms; fifth ' + (got.find((g) => g.id === fifth) || {}).refused
      + '; page ticked ' + ticks + ' times in ' + now() + ' ms');
  };
  const wait = setInterval(() => { if (got.length >= 205 || now() > 14000) { clearInterval(wait); report(); } }, 100);
}
</script></body>
"""; }
