package com.mileline.tracker;

import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.widget.ArrayAdapter;
import android.widget.ListView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

final class HeartRateDevicePicker {
    private final Activity activity;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private static final ParcelUuid HEART_RATE = new ParcelUuid(HeartRateMonitor.SERVICE);
    private final ArrayList<BluetoothDevice> devices = new ArrayList<>();
    private final Map<BluetoothDevice, String> nearby = new LinkedHashMap<>();
    private final ArrayAdapter<String> names;
    private final Runnable timeout = () -> finishScan(false);
    private final BluetoothLeScanner scanner;
    private AlertDialog dialog;
    private boolean scanning;
    private boolean showOtherDevices;

    private final ScanCallback callback = new ScanCallback() {
        @Override
        public void onScanResult(int callbackType, ScanResult result) {
            handler.post(() -> showResult(result));
        }

        @Override
        public void onScanFailed(int errorCode) {
            handler.post(() -> finishScan(true));
        }
    };

    HeartRateDevicePicker(Activity activity, BluetoothAdapter adapter) {
        this.activity = activity;
        scanner = adapter.getBluetoothLeScanner();
        names = new ArrayAdapter<>(activity, android.R.layout.simple_list_item_1);
    }

    void show() {
        if (scanner == null) {
            Toast.makeText(activity, "Turn on Bluetooth, then try again.", Toast.LENGTH_LONG).show();
            return;
        }
        ListView list = new ListView(activity);
        list.setAdapter(names);
        list.setOnItemClickListener((parent, row, index, id) -> {
            HeartRateMonitor.INSTANCE.connect(activity.getApplicationContext(), devices.get(index), names.getItem(index));
            dismiss();
        });
        dialog = new AlertDialog.Builder(activity)
            .setTitle("Connect a heart-rate device")
            .setMessage("Turn on heart-rate broadcasting on your watch or monitor.")
            .setView(list)
            .setNeutralButton("Show other devices", null)
            .setNegativeButton("Cancel", null)
            .create();
        dialog.setOnDismissListener(ignored -> stopScan());
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(button -> {
            showOtherDevices = true;
            button.setEnabled(false);
            for (var entry : nearby.entrySet()) showDevice(entry.getKey(), entry.getValue());
            nearby.clear();
            dialog.setMessage("Select your watch or monitor. Mileline will check whether it provides Bluetooth heart rate.");
        });
        ScanSettings settings = new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build();
        scanning = true;
        try {
            scanner.startScan(null, settings, callback);
            handler.postDelayed(timeout, 12_000);
        } catch (IllegalStateException | SecurityException error) {
            finishScan(true);
        }
    }

    void dismiss() {
        stopScan();
        if (dialog != null) dialog.dismiss();
    }

    private void showResult(ScanResult result) {
        if (!scanning || !result.isConnectable() || result.getScanRecord() == null) return;
        BluetoothDevice device = result.getDevice();
        if (devices.contains(device)) return;
        var record = result.getScanRecord();
        boolean advertisesHeartRate = record.getServiceUuids() != null && record.getServiceUuids().contains(HEART_RATE);
        String label = record.getDeviceName();
        if (label != null) label = label.trim();
        if (advertisesHeartRate) {
            nearby.remove(device);
            showDevice(device, label == null || label.isEmpty() ? "Heart-rate device " + (devices.size() + 1) : label);
        } else if (label != null && !label.isEmpty()) {
            if (showOtherDevices) showDevice(device, label);
            else if (nearby.size() < 50) nearby.put(device, label);
        }
    }

    private void showDevice(BluetoothDevice device, String label) {
        devices.add(device);
        names.add(label);
    }

    private void finishScan(boolean failed) {
        if (!scanning) return;
        stopScan();
        if (failed) dialog.setMessage("Bluetooth scan failed. Check Bluetooth and app permissions, then try again.");
        else if (devices.isEmpty()) dialog.setMessage("No heart-rate devices found. Turn on broadcasting and try again.");
    }

    private void stopScan() {
        handler.removeCallbacks(timeout);
        if (!scanning) return;
        scanning = false;
        try {
            scanner.stopScan(callback);
        } catch (IllegalStateException | SecurityException ignored) {
            // Bluetooth or scan permission may have been turned off.
        }
    }
}
