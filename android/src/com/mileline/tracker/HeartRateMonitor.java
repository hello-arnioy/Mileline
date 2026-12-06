package com.mileline.tracker;

import android.Manifest;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import org.json.JSONArray;

import java.util.UUID;

final class HeartRateMonitor {
    static final UUID SERVICE = UUID.fromString("0000180d-0000-1000-8000-00805f9b34fb");
    private static final UUID MEASUREMENT = UUID.fromString("00002a37-0000-1000-8000-00805f9b34fb");
    private static final UUID CONFIGURATION = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    private static final long STALE_MS = 10_000;
    static final HeartRateMonitor INSTANCE = new HeartRateMonitor();

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable reconnect = () -> {
        retryScheduled = false;
        connectGatt(true);
    };
    private final Runnable timeout = this::retryConnection;
    private Context context;
    private BluetoothDevice device;
    private BluetoothGatt gatt;
    private String name;
    private long lastReading;
    private boolean subscribed;
    private boolean retryScheduled;
    private boolean appVisible;
    private boolean recording;
    private int bpm;
    private volatile String snapshot = new JSONArray().put("No heart-rate device connected").put(false).put(0).put(0L).toString();

    // Bluetooth callbacks and connection state belong to the main thread.
    private final BluetoothGattCallback callback = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt connection, int result, int state) {
            handler.post(() -> {
                if (connection != gatt) return;
                try {
                    if (result != BluetoothGatt.GATT_SUCCESS || state == BluetoothProfile.STATE_DISCONNECTED) {
                        retryConnection();
                    } else if (state == BluetoothProfile.STATE_CONNECTED && !connection.discoverServices()) {
                        retryConnection();
                    }
                } catch (SecurityException error) {
                    fail("Allow Nearby devices to reconnect.");
                }
            });
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt connection, int result) {
            handler.post(() -> subscribe(connection, result));
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt connection, BluetoothGattDescriptor descriptor, int result) {
            handler.post(() -> {
                if (connection != gatt || !CONFIGURATION.equals(descriptor.getUuid())) return;
                if (result == BluetoothGatt.GATT_SUCCESS) {
                    handler.removeCallbacks(timeout);
                    subscribed = true;
                    update(name + " connected");
                } else {
                    fail("Could not subscribe to heart-rate readings.");
                }
            });
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt connection, BluetoothGattCharacteristic characteristic,
                                           byte[] value) {
            if (MEASUREMENT.equals(characteristic.getUuid())) acceptReading(connection, decode(value));
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt connection, BluetoothGattCharacteristic characteristic) {
            if (MEASUREMENT.equals(characteristic.getUuid())) acceptReading(connection, decode(characteristic.getValue()));
        }
    };

    static boolean canConnect(Context context) {
        return Build.VERSION.SDK_INT < 31
            || context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
    }

    boolean hasDevice() {
        return device != null;
    }

    String readSnapshot() {
        return snapshot;
    }

    void setAppVisible(boolean visible) {
        appVisible = visible;
        updateConnection();
    }

    void setRecording(boolean active) {
        recording = active;
        updateConnection();
    }

    void connect(Context appContext, BluetoothDevice selected, String label) {
        disconnect();
        context = appContext;
        device = selected;
        name = label;
        connectGatt(false);
    }

    void disconnect() {
        device = null;
        closeGatt();
        update("No heart-rate device connected");
    }

    private void updateConnection() {
        if (device == null) return;
        if (!appVisible && !recording) {
            closeGatt();
            update(name + " selected");
        } else if (gatt == null && !retryScheduled) {
            connectGatt(true);
        }
    }

    private void connectGatt(boolean retrying) {
        if (device == null || (!appVisible && !recording)) return;
        if (!canConnect(context)) {
            fail("Allow Nearby devices to reconnect.");
            return;
        }
        update((retrying ? "Reconnecting to " : "Connecting to ") + name + "…");
        try {
            gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE);
            if (gatt == null) retryConnection();
            else handler.postDelayed(timeout, 15_000);
        } catch (SecurityException error) {
            fail("Allow Nearby devices to connect.");
        }
    }

    private void subscribe(BluetoothGatt connection, int result) {
        if (connection != gatt) return;
        if (result != BluetoothGatt.GATT_SUCCESS) {
            retryConnection();
            return;
        }
        try {
            var service = connection.getService(SERVICE);
            var characteristic = service == null ? null : service.getCharacteristic(MEASUREMENT);
            var configuration = characteristic == null ? null : characteristic.getDescriptor(CONFIGURATION);
            if (configuration == null || !connection.setCharacteristicNotification(characteristic, true)) {
                fail("This device does not provide standard Bluetooth heart rate.");
                return;
            }
            boolean queued;
            if (Build.VERSION.SDK_INT >= 33) {
                queued = connection.writeDescriptor(configuration, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                    == android.bluetooth.BluetoothStatusCodes.SUCCESS;
            } else {
                configuration.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                queued = connection.writeDescriptor(configuration);
            }
            if (!queued) fail("Could not subscribe to heart-rate readings.");
        } catch (SecurityException error) {
            fail("Allow Nearby devices to connect.");
        }
    }

    static int decode(byte[] value) {
        if (value == null || value.length < 2) return 0;
        int flags = value[0] & 0xff;
        // Bit 2 indicates contact detection support. Bit 1 then indicates contact.
        if ((flags & 0x06) == 0x04) return 0;
        if ((flags & 1) == 0) return value[1] & 0xff;
        if (value.length < 3) return 0;
        return (value[1] & 0xff) | ((value[2] & 0xff) << 8);
    }

    private void acceptReading(BluetoothGatt connection, int reading) {
        handler.post(() -> {
            if (connection != gatt || !subscribed || reading < 1) return;
            long now = SystemClock.elapsedRealtime();
            if (lastReading != 0 && now - lastReading < 900) return;
            lastReading = now;
            bpm = reading;
            update(name + " connected");
            RunRecordingService.recordHeartRate(reading);
        });
    }

    private void retryConnection() {
        closeGatt();
        if (!appVisible && !recording) return;
        update(name + " disconnected. Reconnecting…");
        retryScheduled = true;
        handler.postDelayed(reconnect, 5_000);
    }

    private void fail(String message) {
        disconnect();
        update(message);
    }

    private void closeGatt() {
        handler.removeCallbacks(reconnect);
        retryScheduled = false;
        handler.removeCallbacks(timeout);
        BluetoothGatt connection = gatt;
        gatt = null;
        subscribed = false;
        lastReading = 0;
        bpm = 0;
        if (connection != null) {
            try {
                connection.close();
            } catch (SecurityException ignored) {
                // Android may have revoked Nearby devices while the connection was open.
            }
        }
    }

    private void update(String message) {
        long validUntil = lastReading == 0 ? 0 : System.currentTimeMillis()
            + Math.max(0, STALE_MS - (SystemClock.elapsedRealtime() - lastReading));
        snapshot = new JSONArray().put(message).put(hasDevice()).put(bpm).put(validUntil).toString();
    }
}
