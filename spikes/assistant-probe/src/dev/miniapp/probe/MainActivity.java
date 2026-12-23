package dev.miniapp.probe;
import android.app.Activity; import android.os.Bundle; import android.widget.TextView;
public class MainActivity extends Activity {
  @Override public void onCreate(Bundle b) { super.onCreate(b);
    TextView t = new TextView(this); t.setPadding(60, 200, 60, 60); t.setTextSize(20);
    t.setText("Assistant probe. Set this as the default assistant, then use the assistant gesture."); setContentView(t);
    requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, 1); }
}
