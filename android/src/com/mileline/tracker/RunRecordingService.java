package com.mileline.tracker;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.SystemClock;

import org.json.JSONArray;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

public final class RunRecordingService extends Service {
    private static final String CHANNEL = "run-recording";
    private static final int NOTIFICATION = 1;
    private static final Object LOCK = new Object();

    // Keep the full sequence for a replacement Activity or WebView in the same process.
    private static final List<JSONArray> events = new ArrayList<>();
    private static boolean recording;
    private static RunRecordingService foregroundService;
    private static long segmentStartNanos;

    private LocationManager locations;
    private LocationListener listener;

    static boolean startRecording(Context context) {
        synchronized (LOCK) {
            if (recording) return true;
            try {
                context.startForegroundService(new Intent(context, RunRecordingService.class));
            } catch (IllegalStateException | SecurityException error) {
                return false;
            }
            addEvent(events.isEmpty() ? "start" : "resume");
            segmentStartNanos = SystemClock.elapsedRealtimeNanos();
            recording = true;
            return true;
        }
    }

    static void pauseRecording(Context context) {
        synchronized (LOCK) {
            if (!recording) return;
            recording = false;
            addEvent("pause");
            if (foregroundService != null) {
                foregroundService = null;
                context.stopService(new Intent(context, RunRecordingService.class));
            }
        }
    }

    static void clearRecording() {
        synchronized (LOCK) {
            if (!recording) events.clear();
        }
    }

    static String readEvents(int offset) {
        synchronized (LOCK) {
            JSONArray result = new JSONArray();
            for (int index = Math.max(0, offset); index < events.size(); index++) {
                result.put(events.get(index));
            }
            return result.toString();
        }
    }

    static boolean isRecording() {
        synchronized (LOCK) {
            return recording;
        }
    }

    static void recordHeartRate(int bpm) {
        synchronized (LOCK) {
            if (recording) events.add(new JSONArray().put("heartRate").put(System.currentTimeMillis()).put(bpm));
        }
    }

    private static void addEvent(String type) {
        events.add(new JSONArray().put(type).put(System.currentTimeMillis()));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        synchronized (LOCK) {
            try {
                Notification notification = recordingNotification();
                if (Build.VERSION.SDK_INT >= 29) {
                    int types = ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION;
                    if (HeartRateMonitor.INSTANCE.hasDevice() && HeartRateMonitor.canConnect(this)) {
                        types |= ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE;
                    }
                    startForeground(NOTIFICATION, notification, types);
                } else {
                    startForeground(NOTIFICATION, notification);
                }
                foregroundService = this;
                if (!recording) {
                    stopSelfResult(startId);
                    return START_NOT_STICKY;
                }
                HeartRateMonitor.INSTANCE.setRecording(true);
                if (listener == null) {
                    locations = getSystemService(LocationManager.class);
                    listener = new LocationListener() {
                        @Override
                        public void onLocationChanged(Location location) {
                            synchronized (LOCK) {
                                if (foregroundService == RunRecordingService.this && listener == this) {
                                    recordLocation(location);
                                }
                            }
                        }

                        @Override
                        public void onProviderDisabled(String provider) {
                            synchronized (LOCK) {
                                if (recording && foregroundService == RunRecordingService.this && listener == this) {
                                    addEvent("unavailable");
                                }
                            }
                        }

                        @Override
                        public void onProviderEnabled(String provider) {}

                        @Override
                        public void onStatusChanged(String provider, int status, Bundle extras) {}
                    };
                    locations.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, listener);
                    if (!locations.isProviderEnabled(LocationManager.GPS_PROVIDER)) addEvent("unavailable");
                }
            } catch (IllegalArgumentException | IllegalStateException | SecurityException error) {
                if (recording) addEvent("error");
                recording = false;
                stopSelfResult(startId);
            }
        }
        return START_NOT_STICKY;
    }

    private void recordLocation(Location location) {
        long fix = location.getElapsedRealtimeNanos();
        long age = SystemClock.elapsedRealtimeNanos() - fix;
        if (!recording || fix < segmentStartNanos || age >= TimeUnit.SECONDS.toNanos(15)) return;
        if (!location.hasAccuracy()) return;
        long timestamp = System.currentTimeMillis() - TimeUnit.NANOSECONDS.toMillis(Math.max(0, age));
        events.add(new JSONArray().put("fix").put(timestamp)
            .put(Double.valueOf(location.getLatitude())).put(Double.valueOf(location.getLongitude()))
            .put(Float.valueOf(location.getAccuracy())).put(location.hasSpeed() ? location.getSpeed() : null));
    }

    private Notification recordingNotification() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, "Run recording",
            NotificationManager.IMPORTANCE_LOW));
        Intent open = new Intent(this, MainActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent content = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("Mileline is recording your run")
            .setContentText("Tap to see your route, pause, or finish.")
            .setContentIntent(content)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .build();
    }

    @Override
    public void onDestroy() {
        synchronized (LOCK) {
            if (foregroundService == this) foregroundService = null;
            if (listener != null) {
                locations.removeUpdates(listener);
                listener = null;
            }
        }
        HeartRateMonitor.INSTANCE.setRecording(false);
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
