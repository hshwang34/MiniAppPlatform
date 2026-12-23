package dev.miniapp.widgetprobe;

import android.app.Service;
import android.content.Intent;
import android.hardware.display.DisplayManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;
import android.view.SurfaceControlViewHost;
import android.webkit.WebView;

/** Draws one widget in this process and hands the result to the board. */
public abstract class WidgetService extends Service {
    private SurfaceControlViewHost host;
    private Page page;

    abstract int number();

    @Override public void onCreate() { WebView.setDataDirectorySuffix("w" + number()); }

    @Override public IBinder onBind(Intent intent) {
        return new Messenger(new Handler(Looper.getMainLooper(), this::handle)).getBinder();
    }

    private boolean handle(Message m) {
        Bundle in = m.getData();
        if (in.getString("act") != null) {
            if (in.getString("act").equals("kill")) android.os.Process.killProcess(android.os.Process.myPid());
            page.act(in.getString("act"));
            return true;
        }
        var display = getSystemService(DisplayManager.class).getDisplay(in.getInt("display"));
        host = new SurfaceControlViewHost(createDisplayContext(display), display, in.getBinder("token"));
        page = new Page(this, number());
        host.setView(page.view, in.getInt("width"), in.getInt("height"));
        Bundle out = new Bundle();
        out.putParcelable("surface", host.getSurfacePackage());
        Message reply = Message.obtain();
        reply.setData(out);
        try { m.replyTo.send(reply); } catch (RemoteException e) { stopSelf(); }
        return true;
    }
}
