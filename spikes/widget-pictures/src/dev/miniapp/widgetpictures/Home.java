package dev.miniapp.widgetpictures;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.TransitionDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;

/**
 * The homepage. No web page ever runs in this process: a tile only shows a picture and a line of text.
 * A tap changes something in the app, as a save by the app or the assistant would. In the product, it opens the app.
 */
public class Home extends Activity {
    private static final String TAG = Painter.TAG;
    private static final String[] APPS = {"glasses", "nights", "plants", "days", "run", "movies", "streak", "coffee", "turn", "reading", "coins", "calls", "practice", "tea", "even", "pills"};
    private static final int IDLE = 3000;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Tile> tiles = new ArrayList<>();
    private final ArrayDeque<Bundle> waiting = new ArrayDeque<>();
    private SharedPreferences steps;
    private Messenger painter;
    private ServiceConnection connection;
    private Bundle current;
    private int side;
    private long batch;
    private boolean dark;

    private final class Tile {
        final String app; final JSONArray states; final ImageView picture; final TextView line; final View card; int step; long changed;
        Tile(String app, JSONArray states, ImageView picture, TextView line, View card) { this.app = app; this.states = states; this.picture = picture; this.line = line; this.card = card; step = steps.getInt(app, 0); }

        File file() { return new File(getFilesDir(), app + "-" + step + (dark ? "-dark" : "") + "-" + side + "-" + getResources().getConfiguration().fontScale + ".webp"); }

        /** A picture that is still right is shown at once, with nothing running. */
        void show() {
            Bitmap saved = file().exists() ? BitmapFactory.decodeFile(file().getPath()) : null;
            if (saved != null) { picture.setImageBitmap(saved); say(steps.getString(app + "-line", "")); }
            else { say("Updating…"); ask(this, new Bundle()); }
        }

        void change() {
            step = (step + 1) % states.length();
            steps.edit().putInt(app, step).apply();
            changed = SystemClock.elapsedRealtime();
            // It is out of date from now on. If the new one took long, it would be faded.
            main.postDelayed(late, 500);
            ask(this, new Bundle());
        }

        final Runnable late = new Runnable() { @Override public void run() { picture.setAlpha(.3f); say("Updating…"); } };

        void say(String text) { line.setText(text); card.setContentDescription(app + ". " + text); }

        void take(Bundle out) {
            main.removeCallbacks(late);
            Bitmap next = out.getParcelable("picture", Bitmap.class);
            if (next == null) { picture.setImageDrawable(null); say("Open the app to see it"); return; }
            var before = picture.getDrawable() == null ? new ColorDrawable(Color.TRANSPARENT) : picture.getDrawable() instanceof TransitionDrawable t ? t.getDrawable(1) : picture.getDrawable();
            var fade = new TransitionDrawable(new android.graphics.drawable.Drawable[] {before, new BitmapDrawable(getResources(), next)});
            picture.setImageDrawable(fade);
            picture.setAlpha(1f);
            fade.startTransition(200);
            say(out.getString("label"));
            steps.edit().putString(app + "-line", out.getString("label")).apply();
            if (changed > 0) Log.i(TAG, "change to tile " + app + " ms=" + (SystemClock.elapsedRealtime() - changed));
            changed = 0;
            File file = file();
            new Thread(() -> {
                try (var to = new FileOutputStream(file)) { next.compress(Bitmap.CompressFormat.WEBP_LOSSLESS, 20, to); } catch (IOException e) { Log.i(TAG, "not saved"); }
            }).start();
        }
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        steps = getSharedPreferences("steps", Context.MODE_PRIVATE);
        dark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        getActionBar().hide();
        build();
        act(getIntent());
    }

    private int dp(float n) { return Math.round(n * getResources().getDisplayMetrics().density); }

    private void build() {
        int ground = dark ? 0xFF181C1F : 0xFFDCDFE3, sheet = dark ? 0xFF262C30 : 0xFFF7F8F8, ink = dark ? 0xFFF2F4F5 : 0xFF14181B, soft = dark ? 0xFFA9B1B6 : 0xFF4A5257;
        Typeface font = Typeface.createFromAsset(getAssets(), "font.ttf");
        Typeface plain = Typeface.create(font, 400, false), strong = Typeface.create(font, 600, false);
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(dp(16), dp(72), dp(16), dp(48));
        TextView title = new TextView(this);
        title.setText("16 live tiles");
        title.setTypeface(plain); title.setTextSize(34); title.setTextColor(ink);
        TextView hint = new TextView(this);
        hint.setText("Tap one to change something in that app");
        hint.setTypeface(plain); hint.setTextSize(16); hint.setTextColor(soft); hint.setPadding(0, dp(4), 0, dp(24));
        column.addView(title); column.addView(hint);
        side = (getWindowManager().getCurrentWindowMetrics().getBounds().width() - dp(16 * 2 + 12)) / 2;
        LinearLayout row = null;
        for (int i = 0; i < APPS.length; i++) {
            if (i % 2 == 0) { row = new LinearLayout(this); var p = new LinearLayout.LayoutParams(-1, -2); p.bottomMargin = dp(12); column.addView(row, p); }
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            var shape = new GradientDrawable(); shape.setColor(sheet); shape.setCornerRadius(dp(28));
            card.setBackground(shape); card.setClipToOutline(true);
            ImageView picture = new ImageView(this);
            picture.setScaleType(ImageView.ScaleType.FIT_XY);
            card.addView(picture, new LinearLayout.LayoutParams(side, side));
            TextView name = new TextView(this), line = new TextView(this);
            name.setText(new String(asset("web/" + APPS[i] + "/name.txt")));
            name.setTypeface(strong); name.setTextSize(16); name.setTextColor(ink); name.setPadding(dp(16), dp(12), dp(16), 0);
            line.setTypeface(plain); line.setTextSize(14); line.setTextColor(soft); line.setPadding(dp(16), 0, dp(16), dp(14)); line.setMinLines(2); line.setMaxLines(2);
            card.addView(name); card.addView(line);
            var p = new LinearLayout.LayoutParams(side, -2); if (i % 2 == 1) p.leftMargin = dp(12);
            row.addView(card, p);
            try {
                Tile tile = new Tile(APPS[i], new JSONArray(new String(asset("web/" + APPS[i] + "/states.json"))), picture, line, card);
                card.setOnClickListener(v -> tile.change());
                tiles.add(tile);
            } catch (JSONException e) { throw new IllegalStateException(e); }
        }
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(ground);
        scroll.addView(column);
        setContentView(scroll);
        for (Tile tile : tiles) tile.show();
    }

    private byte[] asset(String path) { try (var in = getAssets().open(path)) { return in.readAllBytes(); } catch (IOException e) { throw new IllegalStateException(e); } }

    private void ask(Tile tile, Bundle in) {
        in.putString("app", tile.app);
        in.putInt("step", tile.step);
        in.putInt("width", side);
        in.putBoolean("dark", dark);
        in.putString("items", String.valueOf(tile.states.opt(tile.step)));
        // Only the newest state of an app is worth drawing.
        if (!in.containsKey("copy")) waiting.removeIf(other -> other.getString("app").equals(tile.app) && !other.containsKey("copy"));
        if (batch == 0) batch = SystemClock.elapsedRealtime();
        // What someone just changed is drawn before everything else that waits.
        if (tile.changed > 0 && !in.containsKey("copy")) waiting.addFirst(in); else waiting.add(in);
        next();
    }

    /** One at a time. The painter's process starts when there is something to draw, and ends soon after. */
    private void next() {
        main.removeCallbacks(rest);
        if (current != null) return;
        if (waiting.isEmpty()) {
            if (batch > 0) Log.i(TAG, "all drawn ms=" + (SystemClock.elapsedRealtime() - batch));
            batch = 0;
            main.postDelayed(rest, IDLE);
            return;
        }
        if (painter == null) { connect(); return; }
        Bundle in = current = waiting.poll();
        send(in, new Messenger(new Handler(Looper.getMainLooper(), reply -> {
            current = null;
            for (Tile tile : tiles) if (tile.app.equals(in.getString("app")) && tile.step == in.getInt("step") && !in.containsKey("copy")) tile.take(reply.getData());
            next();
            return true;
        })));
    }

    private void send(Bundle in, Messenger replyTo) {
        Message m = Message.obtain();
        m.setData(in);
        m.replyTo = replyTo;
        try { painter.send(m); } catch (RemoteException e) { painter = null; }
    }

    private void connect() {
        if (connection != null) return;
        connection = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder binder) { painter = new Messenger(binder); next(); }
            @Override public void onServiceDisconnected(ComponentName name) {
                painter = null;
                Bundle lost = current;
                current = null;
                // Android may end the painter at any time, so the tile is tried once more. Twice means it is the widget.
                if (lost != null && !lost.getBoolean("again")) { lost.putBoolean("again", true); waiting.addFirst(lost); }
                else if (lost != null) Log.i(TAG, "gave up " + lost.getString("app"));
                rest.run();
                next();
            }
        };
        bindService(new Intent(this, Painter.class), connection, BIND_AUTO_CREATE);
    }

    private final Runnable rest = () -> {
        if (connection != null) unbindService(connection);
        connection = null;
        painter = null;
    };

    @Override protected void onDestroy() { super.onDestroy(); main.removeCallbacksAndMessages(null); rest.run(); }

    @Override protected void onNewIntent(Intent intent) { super.onNewIntent(intent); act(intent); }

    /** For the measurements: see run.sh. */
    private void act(Intent intent) {
        String act = intent.getStringExtra("act");
        if (act == null) return;
        int n = intent.getIntExtra("n", 1);
        boolean reuse = intent.getBooleanExtra("reuse", false);
        Log.i(TAG, "--- " + act + " n=" + n + " reuse=" + reuse);
        if (act.equals("many")) for (int i = 0; i < n; i++) { Bundle in = new Bundle(); in.putInt("copy", 1 + i); in.putBoolean("reuse", reuse); ask(tiles.get(i % tiles.size()), in); }
        if (act.equals("save")) for (Tile tile : tiles) { Bundle in = new Bundle(); in.putInt("copy", 0); in.putString("save", tile.app + (dark ? "-dark" : "")); ask(tile, in); }
        if (act.equals("stuck")) for (int i = 0; i < 4; i++) { Bundle in = new Bundle(); in.putInt("copy", 500 + i); in.putBoolean("stuck", i == 1); in.putBoolean("reuse", reuse); ask(tiles.get(i), in); }
        if (act.equals("hostile")) for (int i = 0; i < 4; i++) { Bundle in = new Bundle(); in.putInt("copy", 600 + i); in.putBoolean("long", i == 0); in.putBoolean("die", i == 2); ask(tiles.get(i), in); }
        if (act.equals("change")) tiles.get(n).change();
        if (act.equals("pair")) { waiting.clear(); if (painter == null) { connect(); main.postDelayed(() -> act(intent), 1000); return; } Bundle in = new Bundle(); in.putString("pair", reuse ? "one" : "own"); send(in, null); main.removeCallbacks(rest); }
    }
}
