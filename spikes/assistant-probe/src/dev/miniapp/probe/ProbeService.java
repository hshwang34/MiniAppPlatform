package dev.miniapp.probe;
import android.service.voice.VoiceInteractionService; import android.util.Log;
public class ProbeService extends VoiceInteractionService {
  @Override public void onReady() { super.onReady(); Log.i("PROBE", "SERVICE_READY"); }
}
