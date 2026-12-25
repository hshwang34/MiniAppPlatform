package dev.miniapp.connspike;

import android.content.Context;
import android.health.connect.*;
import android.health.connect.datatypes.*;
import android.os.OutcomeReceiver;
import java.time.*;
import java.util.*;
import java.util.function.Consumer;

/** Health Connect through Android's own classes (Android 14 and later). No library and no Google account. */
final class Health {
  static final String[] READ = { "android.permission.health.READ_STEPS", "android.permission.health.READ_SLEEP", "android.permission.health.READ_HEART_RATE" };
  static final String[] WRITE = { "android.permission.health.WRITE_STEPS", "android.permission.health.WRITE_SLEEP", "android.permission.health.WRITE_HEART_RATE" };

  static String grants(Context c, String[] names) {
    StringBuilder s = new StringBuilder();
    for (String n : names) s.append(n.substring(n.lastIndexOf('.') + 1)).append('=').append(c.checkSelfPermission(n) == 0 ? "granted " : "denied ");
    return s.toString().trim();
  }

  private static TimeInstantRangeFilter lastWeek() {
    return new TimeInstantRangeFilter.Builder().setStartTime(Instant.now().minus(Duration.ofDays(7))).setEndTime(Instant.now().plus(Duration.ofDays(1))).build();
  }

  /** Reads the three kinds and says for each what came back, or that it was refused. */
  static void read(Context c, Consumer<String> say) {
    one(c, StepsRecord.class, "steps", say, r -> "" + r.getCount());
    one(c, SleepSessionRecord.class, "sleep", say, r -> Duration.between(r.getStartTime(), r.getEndTime()).toMinutes() + "min");
    one(c, HeartRateRecord.class, "heart", say, r -> { StringBuilder s = new StringBuilder(); for (HeartRateRecord.HeartRateSample x : r.getSamples()) s.append(x.getBeatsPerMinute()).append("bpm "); return s.toString().trim(); });
  }

  private static <T extends android.health.connect.datatypes.Record> void one(Context c, Class<T> type, String name, Consumer<String> say, java.util.function.Function<T, String> show) {
    try {
      c.getSystemService(HealthConnectManager.class).readRecords(new ReadRecordsRequestUsingFilters.Builder<>(type).setTimeRangeFilter(lastWeek()).build(),
        c.getMainExecutor(), new OutcomeReceiver<ReadRecordsResponse<T>, HealthConnectException>() {
          @Override public void onResult(ReadRecordsResponse<T> response) {
            List<String> values = new ArrayList<>();
            for (T r : response.getRecords()) values.add(show.apply(r) + " from " + r.getMetadata().getDataOrigin().getPackageName());
            say.accept("RESULT health " + name + " read " + values.size() + " " + values);
          }
          @Override public void onError(HealthConnectException e) { say.accept("RESULT health " + name + " refused: code " + e.getErrorCode() + " " + e.getMessage()); }
        });
    } catch (Exception e) { say.accept("RESULT health " + name + " refused: " + e); }
  }

  /** Made-up values, so that there is something to read. */
  static void seed(Context c, Consumer<String> say) {
    Instant end = Instant.now().minus(Duration.ofHours(2)), start = end.minus(Duration.ofHours(7));
    Metadata made = new Metadata.Builder().build();
    List<android.health.connect.datatypes.Record> records = List.of(
      new StepsRecord.Builder(made, start, end, 4321).build(),
      new SleepSessionRecord.Builder(made, start, end).build(),
      new HeartRateRecord.Builder(made, start, end, List.of(new HeartRateRecord.HeartRateSample(61, start.plusSeconds(60)), new HeartRateRecord.HeartRateSample(64, start.plusSeconds(120)))).build());
    try {
      c.getSystemService(HealthConnectManager.class).insertRecords(records, c.getMainExecutor(), new OutcomeReceiver<InsertRecordsResponse, HealthConnectException>() {
        @Override public void onResult(InsertRecordsResponse r) { say.accept("RESULT seeded " + r.getRecords().size() + " records"); }
        @Override public void onError(HealthConnectException e) { say.accept("RESULT seed refused: code " + e.getErrorCode() + " " + e.getMessage()); }
      });
    } catch (Exception e) { say.accept("RESULT seed refused: " + e); }
  }

  /** Takes this app's own records out again. Health Connect keeps them when the app is removed. */
  static void clear(Context c, Consumer<String> say) {
    for (Class<? extends android.health.connect.datatypes.Record> type : List.of(StepsRecord.class, SleepSessionRecord.class, HeartRateRecord.class)) {
      try {
        c.getSystemService(HealthConnectManager.class).deleteRecords(type, lastWeek(), c.getMainExecutor(), new OutcomeReceiver<Void, HealthConnectException>() {
          @Override public void onResult(Void v) { say.accept("RESULT cleared " + type.getSimpleName()); }
          @Override public void onError(HealthConnectException e) { say.accept("RESULT clear refused: " + e.getMessage()); }
        });
      } catch (Exception e) { say.accept("RESULT clear refused: " + e); }
    }
  }
}
