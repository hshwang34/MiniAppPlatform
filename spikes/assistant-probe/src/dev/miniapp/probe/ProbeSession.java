package dev.miniapp.probe;
import android.content.Context; import android.graphics.Color; import android.media.*; import android.os.*;
import android.service.voice.VoiceInteractionSession; import android.util.Log; import android.view.*; import android.widget.*;
public class ProbeSession extends VoiceInteractionSession {
  private final Handler ui = new Handler(Looper.getMainLooper());
  private ProgressBar bar; private TextView text; private volatile Thread worker;
  ProbeSession(Context c) { super(c); }
  @Override public View onCreateContentView() {
    Context c = getContext(); FrameLayout root = new FrameLayout(c);
    root.setOnClickListener(v -> hide());
    LinearLayout p = new LinearLayout(c); p.setOrientation(LinearLayout.VERTICAL); p.setPadding(60, 60, 60, 120); p.setBackgroundColor(Color.rgb(18, 64, 224)); p.setClickable(true);
    text = new TextView(c); text.setTextColor(Color.WHITE); text.setTextSize(22); text.setText("Listening");
    bar = new ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal); bar.setMax(100);
    p.addView(text); p.addView(bar, new LinearLayout.LayoutParams(-1, 80));
    root.addView(p, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM)); return root;
  }
  @Override public void onShow(Bundle args, int flags) { super.onShow(args, flags); Log.i("PROBE", "SHOWN flags=" + flags); listen(); }
  @Override public void onHide() { super.onHide(); worker = null; Log.i("PROBE", "HIDDEN"); }
  private void listen() {
    Thread t = new Thread(() -> {
      AudioRecord r = null;
      try {
        int rate = 16000, n = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        r = new AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(n, 6400));
        r.startRecording(); short[] b = new short[3200];
        while (worker == Thread.currentThread()) {
          int got = r.read(b, 0, b.length); if (got <= 0) { Log.e("PROBE", "READ " + got); break; }
          double s = 0; for (int i = 0; i < got; i++) s += (double) b[i] * b[i];
          int rms = (int) Math.sqrt(s / got); Log.i("PROBE", "LEVEL " + rms);
          int pct = (int) Math.min(100, rms / 30); ui.post(() -> { bar.setProgress(pct); text.setText("Listening. Level " + rms); });
        }
      } catch (Exception e) { Log.e("PROBE", "MIC_FAILED " + e); ui.post(() -> text.setText("Microphone failed")); }
      finally { if (r != null) r.release(); }
    });
    worker = t; t.start();
  }
}
