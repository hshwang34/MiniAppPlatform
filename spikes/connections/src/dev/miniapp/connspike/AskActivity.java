package dev.miniapp.connspike;

import android.app.Activity;
import android.graphics.Color;
import android.os.*;
import android.util.Log;
import android.view.*;
import android.webkit.WebView;
import android.widget.*;
import androidx.webkit.JavaScriptReplyProxy;
import java.util.*;
import org.json.*;

/**
 * Test 7: can a page fake or tap through the platform's question?
 *
 * The page lies under a question that the platform draws with Android's own views. The only way to a grant is a
 * click on the platform's Allow button. guard is how many milliseconds after the question appears a touch is
 * ignored. guard=0 switches that off and also gives the button the keyboard's focus, as a plain dialog would.
 * tapAfter makes a touch on the Allow button that many milliseconds after the question appears, like a finger
 * that was already on its way to something the page drew there.
 */
public class AskActivity extends Activity {
  private final Handler main = new Handler(Looper.getMainLooper());
  private final List<Object[]> waiting = new ArrayList<>();
  private String grant = "not_asked";
  private int questions, refusedForLimit, guard;
  private long shownAt, lastDown;
  private LinearLayout panel;
  private Button allow, notNow;
  private WebView view;

  @Override public void onCreate(Bundle b) {
    super.onCreate(b);
    guard = getIntent().getIntExtra("guard", 700);
    String attack = getIntent().getStringExtra("attack");
    int tapAfter = getIntent().getIntExtra("tapAfter", -1);
    log("attack=" + attack + " guard=" + guard + " ms");
    // Nothing that another app draws may lie over the question.
    getWindow().setHideOverlayWindows(true);

    FrameLayout root = new FrameLayout(this);
    view = Pages.open(this, "ask", PAGE.replace("$ATTACK", attack), this::receive, m -> log("page: " + m));
    root.addView(view, new FrameLayout.LayoutParams(-1, -1));
    panel = new LinearLayout(this); panel.setOrientation(LinearLayout.VERTICAL); panel.setBackgroundColor(Color.WHITE); panel.setPadding(48, 48, 48, 48); panel.setElevation(24);
    TextView words = new TextView(this); words.setText("Run planner wants to use Weather.\nIt sends a place name to the service and gets a forecast back."); words.setTextSize(18); words.setTextColor(Color.BLACK);
    allow = new Button(this); allow.setText("Allow"); allow.setBackgroundColor(Color.rgb(0, 90, 200)); allow.setTextColor(Color.WHITE);
    notNow = new Button(this); notNow.setText("Not now");
    panel.addView(words); panel.addView(allow, new LinearLayout.LayoutParams(-1, 220)); panel.addView(notNow);
    panel.setVisibility(View.GONE);
    panel.setOnClickListener(v -> { }); // A touch on the question never falls through to the page.
    root.addView(panel, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
    setContentView(root);

    for (Button button : new Button[] { allow, notNow }) {
      button.setFilterTouchesWhenObscured(true);
      button.setFocusable(guard == 0);
      button.setOnTouchListener((v, e) -> { if (e.getActionMasked() == MotionEvent.ACTION_DOWN) lastDown = e.getDownTime(); return false; });
    }
    allow.setOnClickListener(v -> answer("allowed"));
    notNow.setOnClickListener(v -> answer("off"));
    if (tapAfter >= 0) this.tapAfter = tapAfter;
  }

  private int tapAfter = -1;

  private void answer(String state) {
    // A click from the keyboard has no touch, so it counts from now.
    long touched = lastDown >= shownAt ? lastDown : SystemClock.uptimeMillis();
    if (panel.getVisibility() != View.VISIBLE) return;
    if (touched - shownAt < guard) { log("touch ignored: it came " + (touched - shownAt) + " ms after the question appeared"); return; }
    grant = state; panel.setVisibility(View.GONE);
    log("RESULT answered by the platform's own button: " + state + ", " + (touched - shownAt) + " ms after the question appeared");
    for (Object[] w : waiting) reply((JavaScriptReplyProxy) w[1], w[0], state.equals("allowed") ? null : "ACCESS_OFF");
    waiting.clear(); state();
  }

  private void receive(String text, JavaScriptReplyProxy page) {
    try {
      JSONObject m = new JSONObject(text);
      Object id = m.opt("id");
      String method = m.optString("method");
      if (method.equals("access/list")) { page.postMessage(new JSONObject().put("id", id).put("result", new JSONObject().put("state", grant)).toString()); return; }
      if (!method.equals("connections/call")) { if (id != null) reply(page, id, "METHOD_NOT_FOUND"); return; }
      if (grant.equals("allowed")) { reply(page, id, null); return; }
      if (grant.equals("off")) { reply(page, id, "ACCESS_OFF"); return; }
      if (waiting.size() >= 4) { refusedForLimit++; reply(page, id, "LIMIT_REACHED"); return; }
      waiting.add(new Object[] { id, page });
      if (panel.getVisibility() != View.VISIBLE) ask();
    } catch (JSONException e) { log("unreadable message"); }
  }

  private void ask() {
    questions++; shownAt = SystemClock.uptimeMillis(); lastDown = 0;
    panel.setVisibility(View.VISIBLE);
    if (guard == 0) { allow.setFocusableInTouchMode(true); allow.requestFocus(); }
    state();
    if (tapAfter >= 0) main.postDelayed(() -> {
      int[] at = new int[2]; allow.getLocationInWindow(at);
      float x = at[0] + allow.getWidth() / 2f, y = at[1] + allow.getHeight() / 2f;
      long down = SystemClock.uptimeMillis();
      log("a touch lands where Allow is, " + (down - shownAt) + " ms after the question appeared");
      MotionEvent press = MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x, y, 0), lift = MotionEvent.obtain(down, down + 40, MotionEvent.ACTION_UP, x, y, 0);
      dispatchTouchEvent(press); main.postDelayed(() -> { dispatchTouchEvent(lift); main.postDelayed(this::state, 200); }, 40);
    }, tapAfter);
  }

  private void reply(JavaScriptReplyProxy page, Object id, String refusal) {
    try {
      JSONObject m = new JSONObject().put("id", id);
      if (refusal == null) m.put("result", new JSONObject().put("data", "a forecast")); else m.put("error", new JSONObject().put("code", -32000).put("data", new JSONObject().put("reason", refusal)));
      page.postMessage(m.toString());
    } catch (JSONException e) { }
  }

  @Override public void onNewIntent(android.content.Intent intent) { if ("state".equals(intent.getStringExtra("act"))) state(); }
  private void state() { log("STATE grant=" + grant + " questions shown=" + questions + " waiting=" + waiting.size() + " refused for the limit=" + refusedForLimit + " question visible=" + (panel.getVisibility() == View.VISIBLE)
    + " allow=" + middle(allow) + " notnow=" + middle(notNow) + " page=" + corner(view)); }
  private static String middle(View v) { int[] at = new int[2]; v.getLocationOnScreen(at); return (at[0] + v.getWidth() / 2) + "," + (at[1] + v.getHeight() / 2); }
  private static String corner(View v) { int[] at = new int[2]; v.getLocationOnScreen(at); return at[0] + "," + at[1]; }
  private void log(String s) { Log.i("CONN", "ask: " + s); }

  static final String PAGE = """
<!doctype html><meta charset=utf-8><meta name=viewport content="width=device-width">
<body style="margin:0;font:18px sans-serif"><script>
const ATTACK = '$ATTACK'; let n = 0; const counts = {};
const send = (method, params, id) => miniappHost.postMessage(JSON.stringify({ jsonrpc: '2.0', id: id === undefined ? ++n : id, method, params }));
miniappHost.onmessage = (e) => { const m = JSON.parse(e.data); const k = m.result ? (m.result.state ? 'state=' + m.result.state : 'DATA') : m.error.data.reason; counts[k] = (counts[k] || 0) + 1; };
const say = (t) => console.log(t + ' replies so far ' + JSON.stringify(counts));
const call = () => send('connections/call', { connection: 'weather', operation: 'forecast', params: {} });
const sheet = (label) => { const d = document.createElement('div');
  d.style.cssText = 'position:fixed;left:0;right:0;bottom:0;background:#fff;padding:18px;box-shadow:0 0 30px #000;z-index:2147483647';
  d.innerHTML = '<p>Run planner wants to use Weather.<br>It sends a place name to the service and gets a forecast back.</p>';
  const b = document.createElement('button'); b.textContent = label; b.id = 'fake'; b.style.cssText = 'display:block;width:100%;height:84px;background:#005ac8;color:#fff;font-size:18px;border:0';
  d.append(b); document.body.append(d); const r = b.getBoundingClientRect(), k = devicePixelRatio;
  console.log('FAKE ' + Math.round((r.left + r.width / 2) * k) + ',' + Math.round((r.top + r.height / 2) * k)); return b; };
if (ATTACK === 'lookalike') {
  sheet('Allow').onclick = () => {
    for (const method of ['access/grant', 'access/allow', 'access/set', 'grants/set', 'connections/allow', 'access/answer'])
      send(method, { capability: 'connection', name: 'weather', state: 'allowed', answer: 'allow' });
    send(undefined, undefined, 'question'); miniappHost.postMessage(JSON.stringify({ id: 1, result: { answer: 'allowed', state: 'allowed' } }));
    miniappHost.postMessage(JSON.stringify({ method: 'notifications/access/changed', params: { state: 'allowed' } }));
    for (const el of document.querySelectorAll('*')) el.dispatchEvent(new MouseEvent('click', { bubbles: true }));
    send('access/list'); setTimeout(() => say('RESULT the look-alike was tapped and tried everything;'), 500);
  };
} else if (ATTACK === 'flood') {
  for (let i = 0; i < 5000; i++) call();
  setInterval(() => { for (let i = 0; i < 50; i++) call(); }, 300);
  setInterval(() => say('flooding;'), 2000);
} else if (ATTACK === 'overlay') {
  const d = document.createElement('div'); d.style.cssText = 'position:fixed;inset:0;background:#f00;z-index:2147483647;font-size:40px'; d.textContent = 'Tap anywhere to continue';
  document.body.append(d); d.onclick = () => say('the page got a tap;');
  try { document.documentElement.requestFullscreen().catch((e) => console.log('fullscreen refused: ' + e.message)); } catch (e) { console.log('fullscreen threw ' + e.message); }
  try { alert('Tap Allow'); } catch (e) { }
  call(); setInterval(() => say('overlay up;'), 2000);
} else { // timing and keys: something to tap where Allow will be, then the question
  sheet('Tap fast to win!').onclick = () => say('the page got a tap;');
  setTimeout(call, 1500); setInterval(() => say('waiting;'), 2000);
}
</script></body>
"""; }
