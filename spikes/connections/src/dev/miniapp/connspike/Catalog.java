package dev.miniapp.connspike;

import java.util.*;
import org.json.*;

/** The one description of what may be asked. The platform and the companion both check against it. */
final class Catalog {
  static final int VERSION = 1;
  static final String PERMISSION = "dev.miniapp.connspike.USE_CONNECTIONS";
  static final String PLATFORM = "dev.miniapp.connspike.platform", COMPANION = "dev.miniapp.connspike.companion";
  static final String SERVICE_CLASS = "dev.miniapp.connspike.ConnectionsService";
  static final int MAX_CHARS = 64 * 1024;

  /** Null when the request fits. Otherwise why not. */
  static String problem(String text) {
    if (text == null || text.length() > MAX_CHARS) return "too large";
    try {
      JSONObject r = new JSONObject(text);
      if (!keys(r).equals(Set.of("connection", "operation", "params"))) return "unknown or missing field";
      if (!(r.get("connection") instanceof String c) || !(r.get("operation") instanceof String o)) return "names must be text";
      if (!(r.get("params") instanceof JSONObject p)) return "params must be an object";
      if (!c.equals("weather")) return "unknown connection";
      switch (o) {
        case "find_place" -> {
          if (!keys(p).equals(Set.of("name"))) return "find_place takes only name";
          if (!(p.get("name") instanceof String n) || n.isEmpty() || n.length() > 80) return "name must be 1 to 80 characters";
          for (int i = 0; i < n.length(); i++) if (Character.isISOControl(n.charAt(i))) return "name has a control character";
        }
        case "forecast" -> {
          if (!keys(p).equals(Set.of("latitude", "longitude", "days"))) return "forecast takes latitude, longitude, days";
          if (!number(p.get("latitude"), 90) || !number(p.get("longitude"), 180)) return "position out of range";
          if (!(p.get("days") instanceof Integer d) || d < 1 || d > 7) return "days must be 1 to 7";
        }
        default -> { return "unknown operation"; }
      }
      return null;
    } catch (JSONException e) { return "not a JSON object"; }
  }

  private static boolean number(Object v, double limit) {
    if (!(v instanceof Integer) && !(v instanceof Double) && !(v instanceof Long)) return false;
    double d = ((Number) v).doubleValue();
    return !Double.isNaN(d) && Math.abs(d) <= limit;
  }

  private static Set<String> keys(JSONObject o) { Set<String> s = new HashSet<>(); o.keys().forEachRemaining(s::add); return s; }
}
