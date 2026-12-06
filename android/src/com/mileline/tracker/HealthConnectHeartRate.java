package com.mileline.tracker;

import android.health.connect.HealthConnectException;
import android.health.connect.HealthConnectManager;
import android.health.connect.ReadRecordsRequestUsingFilters;
import android.health.connect.ReadRecordsResponse;
import android.health.connect.TimeInstantRangeFilter;
import android.health.connect.datatypes.HeartRateRecord;
import android.os.OutcomeReceiver;

import org.json.JSONArray;
import org.json.JSONException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

final class HealthConnectHeartRate {
    static final String READ_PERMISSION = "android.permission.health.READ_HEART_RATE";
    private static final long NO_PAGE = -1;

    private static final class Window {
        final long start;
        final long end;

        Window(long start, long end) {
            this.start = start;
            this.end = end;
        }
    }

    private final HealthConnectManager manager;
    private final Executor executor;
    private final Consumer<JSONArray> onResult;
    private final List<Window> windows;
    private final TimeInstantRangeFilter range;
    private final Set<Long> readTokens = new HashSet<>();
    private final TreeMap<String, TreeMap<Long, Long>> bySource = new TreeMap<>();

    static void read(HealthConnectManager manager, Executor executor, String encodedWindows,
                     Consumer<JSONArray> onResult) {
        try {
            new HealthConnectHeartRate(manager, executor, encodedWindows, onResult).readPage(NO_PAGE);
        } catch (IllegalArgumentException | JSONException error) {
            onResult.accept(new JSONArray().put("invalid"));
        }
    }

    private HealthConnectHeartRate(HealthConnectManager manager, Executor executor, String encodedWindows,
                                  Consumer<JSONArray> onResult) throws JSONException {
        this.manager = manager;
        this.executor = executor;
        this.onResult = onResult;
        windows = new ArrayList<>();
        JSONArray requested = new JSONArray(encodedWindows);
        long previousEnd = 0;
        for (int i = 0; i < requested.length(); i++) {
            JSONArray values = requested.getJSONArray(i);
            long start = values.getLong(0);
            long end = values.getLong(1);
            if (start <= 0 || start < previousEnd || end <= start) throw new IllegalArgumentException();
            windows.add(new Window(start, end));
            previousEnd = end;
        }
        if (windows.isEmpty()) throw new IllegalArgumentException();
        range = new TimeInstantRangeFilter.Builder()
            .setStartTime(Instant.ofEpochMilli(windows.get(0).start))
            .setEndTime(Instant.ofEpochMilli(previousEnd))
            .build();
    }

    private void readPage(long token) {
        if (!readTokens.add(token)) {
            onResult.accept(new JSONArray().put("retry"));
            return;
        }
        var request = new ReadRecordsRequestUsingFilters.Builder<>(HeartRateRecord.class).setTimeRangeFilter(range);
        if (token != NO_PAGE) request.setPageToken(token);
        try {
            manager.readRecords(request.build(), executor, new OutcomeReceiver<ReadRecordsResponse<HeartRateRecord>, HealthConnectException>() {
                @Override
                public void onResult(ReadRecordsResponse<HeartRateRecord> page) {
                    for (HeartRateRecord record : page.getRecords()) addRecord(record);
                    long next = page.getNextPageToken();
                    if (next == NO_PAGE) onResult.accept(summarize());
                    else readPage(next);
                }

                @Override
                public void onError(HealthConnectException error) {
                    String result = error.getErrorCode() == HealthConnectException.ERROR_SECURITY ? "permission" : "retry";
                    onResult.accept(new JSONArray().put(result));
                }
            });
        } catch (SecurityException error) {
            onResult.accept(new JSONArray().put("permission"));
        } catch (IllegalArgumentException | IllegalStateException error) {
            onResult.accept(new JSONArray().put("retry"));
        }
    }

    private void addRecord(HeartRateRecord record) {
        String source = record.getMetadata().getDataOrigin().getPackageName();
        for (var sample : record.getSamples()) {
            long timestamp = sample.getTime().toEpochMilli();
            long bpm = sample.getBeatsPerMinute();
            if (bpm <= 0 || !includes(timestamp)) continue;
            bySource.computeIfAbsent(source, ignored -> new TreeMap<>()).merge(timestamp, bpm, Math::max);
        }
    }

    private boolean includes(long timestamp) {
        int low = 0;
        int high = windows.size() - 1;
        while (low <= high) {
            int middle = (low + high) >>> 1;
            Window window = windows.get(middle);
            if (timestamp < window.start) high = middle - 1;
            else if (timestamp >= window.end) low = middle + 1;
            else return true;
        }
        return false;
    }

    private JSONArray summarize() {
        TreeMap<Long, Long> best = null;
        int bestCoverage = 0;
        for (var samples : bySource.values()) {
            int coverage = 0;
            long lastMinute = -1;
            for (long timestamp : samples.keySet()) {
                long minute = timestamp / 60_000;
                if (minute != lastMinute) coverage++;
                lastMinute = minute;
            }
            if (best == null || coverage > bestCoverage || (coverage == bestCoverage && samples.size() > best.size())) {
                best = samples;
                bestCoverage = coverage;
            }
        }
        if (best == null) return new JSONArray().put("empty");
        long total = 0;
        long peak = 0;
        for (long bpm : best.values()) {
            total += bpm;
            peak = Math.max(peak, bpm);
        }
        return new JSONArray().put("saved").put(Math.round((double) total / best.size())).put(peak).put(best.size());
    }
}
