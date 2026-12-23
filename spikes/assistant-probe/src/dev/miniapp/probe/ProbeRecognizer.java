package dev.miniapp.probe;
import android.content.Intent; import android.speech.*;
/** Android requires an assistant to name a recognizer. This one is a stub. */
public class ProbeRecognizer extends RecognitionService {
  @Override protected void onStartListening(Intent i, Callback c) { try { c.error(SpeechRecognizer.ERROR_CLIENT); } catch (android.os.RemoteException e) { } }
  @Override protected void onCancel(Callback c) { }
  @Override protected void onStopListening(Callback c) { }
}
