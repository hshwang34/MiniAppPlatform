package dev.miniapp.probe;
import android.os.Bundle; import android.service.voice.*;
public class ProbeSessionService extends VoiceInteractionSessionService {
  @Override public VoiceInteractionSession onNewSession(Bundle b) { return new ProbeSession(this); }
}
