package dev.miniapp.widgetprobe;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;
import android.util.Log;
import android.view.SurfaceControlViewHost;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.widget.LinearLayout;

/** The board. "mode" is shared (every widget here) or split (a process each). "act" and "n" pick on one widget. */
public class Main extends Activity {
    private final Page[] pages = new Page[4];
    private final Messenger[] services = new Messenger[4];

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(0, 150, 0, 100);
        setContentView(column);
        boolean split = "split".equals(getIntent().getStringExtra("mode"));
        for (int n = 0; n < 4; n++) {
            var size = new LinearLayout.LayoutParams(-1, 0, 1);
            size.setMargins(40, 15, 40, 15);
            if (split) column.addView(remote(n), size);
            else column.addView((pages[n] = new Page(this, n)).view, size);
        }
    }

    private SurfaceView remote(int n) {
        SurfaceView view = new SurfaceView(this);
        view.setZOrderOnTop(true);
        view.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override public void surfaceCreated(SurfaceHolder holder) {
                bindService(new Intent().setClassName(Main.this, "dev.miniapp.widgetprobe.W" + n), new ServiceConnection() {
                    @Override public void onServiceConnected(ComponentName name, IBinder binder) {
                        if (services[n] != null) return; // Started again after it was ended.
                        services[n] = new Messenger(binder);
                        Bundle in = new Bundle();
                        in.putBinder("token", view.getHostToken());
                        in.putInt("display", getDisplay().getDisplayId());
                        in.putInt("width", view.getWidth());
                        in.putInt("height", view.getHeight());
                        send(n, in, new Messenger(new Handler(Looper.getMainLooper(), reply -> {
                            view.setChildSurfacePackage(reply.getData().getParcelable("surface",
                                SurfaceControlViewHost.SurfacePackage.class));
                            return true;
                        })));
                    }
                    @Override public void onServiceDisconnected(ComponentName name) { Log.i(Page.TAG, "w" + n + " process ended"); }
                }, BIND_AUTO_CREATE);
            }
            @Override public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {}
            @Override public void surfaceDestroyed(SurfaceHolder holder) {}
        });
        return view;
    }

    private void send(int n, Bundle data, Messenger replyTo) {
        Message m = Message.obtain();
        m.setData(data);
        m.replyTo = replyTo;
        try { services[n].send(m); } catch (RemoteException e) { Log.i(Page.TAG, "w" + n + " unreachable"); }
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        String act = intent.getStringExtra("act");
        int n = intent.getIntExtra("n", 0);
        Log.i(Page.TAG, "--- " + act + " w" + n);
        if (pages[n] != null) { pages[n].act(act); return; }
        Bundle in = new Bundle();
        in.putString("act", act);
        send(n, in, null);
    }
}
