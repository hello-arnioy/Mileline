package com.mileline.tracker;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothManager;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.health.connect.HealthConnectManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Base64;
import android.view.WindowInsets;
import android.webkit.GeolocationPermissions;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.UUID;

import org.json.JSONArray;

public final class MainActivity extends Activity {
    private static final String HOST = "appassets.androidplatform.net";
    private static final String ORIGIN = "https://" + HOST;
    private static final int LOCATION = 1;
    private static final int SAVE_FILE = 2;
    private static final int NOTIFICATIONS = 3;
    private static final int HEART_RATE = 4;
    private static final int HEALTH_CONNECT = 5;
    private static final int BACKGROUND = Color.rgb(21, 19, 17);

    private WebView app;
    private boolean locationPermissionPending;
    private boolean recordingRequested;
    private boolean heartRatePickerRequested;
    private HeartRateDevicePicker heartRatePicker;
    private String pendingHealthWindows;
    private boolean healthReadInProgress;
    private GeolocationPermissions.Callback locationRequest;
    private byte[] pendingExport;
    private String exportSuccess;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        FrameLayout container = new FrameLayout(this);
        container.setBackgroundColor(BACKGROUND);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            container.setOnApplyWindowInsetsListener((view, insets) -> {
                var safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
                return insets;
            });
        } else {
            getWindow().setStatusBarColor(BACKGROUND);
            getWindow().setNavigationBarColor(BACKGROUND);
        }

        app = new WebView(this);
        app.setBackgroundColor(BACKGROUND);
        WebSettings settings = app.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setGeolocationEnabled(true);
        settings.setUserAgentString(settings.getUserAgentString() + " Mileline/1.8.0");
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        app.setWebViewClient(new LocalAppClient());
        app.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback callback) {
                if (!ORIGIN.equals(origin) && !(ORIGIN + "/").equals(origin)) {
                    callback.invoke(origin, false, false);
                    return;
                }
                if (hasPreciseLocation()) {
                    callback.invoke(origin, true, false);
                    return;
                }
                if (locationRequest != null) {
                    callback.invoke(origin, false, false);
                    return;
                }
                locationRequest = (ignored, granted, remember) -> callback.invoke(origin, granted, false);
                requestPreciseLocation();
            }
        });
        app.addJavascriptInterface(new AndroidActions(), "MilelineAndroid");
        container.addView(app);
        setContentView(container);
        app.loadUrl(ORIGIN + "/index.html");
    }

    private boolean hasPreciseLocation() {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestPreciseLocation() {
        if (locationPermissionPending) return;
        locationPermissionPending = true;
        requestPermissions(new String[]{
            Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION
        }, LOCATION);
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request == HEALTH_CONNECT) {
            String windows = pendingHealthWindows;
            pendingHealthWindows = null;
            if (windows != null) {
                if (hasHeartRateReadPermission()) readHealthConnect(windows);
                else sendHealthResult(new JSONArray().put("permission"));
            }
            return;
        }
        if (request == HEART_RATE) {
            if (canScanHeartRateDevices()) showHeartRatePicker();
            else showHeartRatePermissionMessage();
            return;
        }
        if (request != LOCATION) return;
        locationPermissionPending = false;
        boolean granted = hasPreciseLocation();
        if (locationRequest != null) {
            var callback = locationRequest;
            locationRequest = null;
            callback.invoke(ORIGIN, granted, false);
        }
        if (heartRatePickerRequested) {
            heartRatePickerRequested = false;
            if (granted) showHeartRatePicker();
            else showHeartRatePermissionMessage();
        }
        if (recordingRequested) {
            recordingRequested = false;
            if (granted) startRecording();
            else notifyRecordingRequest("permission");
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        HeartRateMonitor.INSTANCE.setAppVisible(true);
    }

    @Override
    protected void onStop() {
        if (heartRatePicker != null) {
            heartRatePicker.dismiss();
            heartRatePicker = null;
        }
        HeartRateMonitor.INSTANCE.setAppVisible(false);
        super.onStop();
    }

    private boolean canScanHeartRateDevices() {
        if (Build.VERSION.SDK_INT < 31) return hasPreciseLocation();
        return HeartRateMonitor.canConnect(this)
            && checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestHeartRatePicker() {
        if (RunRecordingService.isRecording()) return;
        if (canScanHeartRateDevices()) {
            showHeartRatePicker();
        } else if (Build.VERSION.SDK_INT >= 31) {
            requestPermissions(new String[]{ Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT },
                HEART_RATE);
        } else {
            heartRatePickerRequested = true;
            requestPreciseLocation();
        }
    }

    private void showHeartRatePermissionMessage() {
        String message = Build.VERSION.SDK_INT >= 31 ? "Allow Nearby devices to scan for a heart-rate monitor."
            : "Allow precise location to scan for Bluetooth devices on this version of Android.";
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private void showHeartRatePicker() {
        if (RunRecordingService.isRecording()) return;
        BluetoothManager bluetooth = getSystemService(BluetoothManager.class);
        var adapter = bluetooth == null ? null : bluetooth.getAdapter();
        if (adapter == null || !getPackageManager().hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)) {
            Toast.makeText(this, "This phone does not support Bluetooth Low Energy.", Toast.LENGTH_LONG).show();
        } else if (!adapter.isEnabled()) {
            Toast.makeText(this, "Turn on Bluetooth, then try again.", Toast.LENGTH_LONG).show();
        } else {
            if (heartRatePicker != null) heartRatePicker.dismiss();
            heartRatePicker = new HeartRateDevicePicker(this, adapter);
            heartRatePicker.show();
        }
    }

    private boolean healthConnectAvailable() {
        return Build.VERSION.SDK_INT >= 34 && getSystemService(HealthConnectManager.class) != null;
    }

    private boolean hasHeartRateReadPermission() {
        return checkSelfPermission(HealthConnectHeartRate.READ_PERMISSION) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestHealthImport(String windows) {
        if (healthReadInProgress || pendingHealthWindows != null) return;
        if (!healthConnectAvailable()) {
            sendHealthResult(new JSONArray().put("unavailable"));
        } else if (hasHeartRateReadPermission()) {
            readHealthConnect(windows);
        } else {
            pendingHealthWindows = windows;
            requestPermissions(new String[]{HealthConnectHeartRate.READ_PERMISSION}, HEALTH_CONNECT);
        }
    }

    private void readHealthConnect(String windows) {
        HealthConnectManager manager = getSystemService(HealthConnectManager.class);
        if (manager == null) {
            sendHealthResult(new JSONArray().put("unavailable"));
            return;
        }
        healthReadInProgress = true;
        HealthConnectHeartRate.read(manager, getMainExecutor(), windows, result -> {
            healthReadInProgress = false;
            sendHealthResult(result);
        });
    }

    private void sendHealthResult(JSONArray result) {
        if (!isDestroyed()) app.evaluateJavascript("window.onHealthConnectResult(" + result + ")", null);
    }

    private void startRecording() {
        if (!hasPreciseLocation()) {
            recordingRequested = true;
            requestPreciseLocation();
            return;
        }

        boolean started = RunRecordingService.startRecording(this);
        notifyRecordingRequest(started ? "started" : "unavailable");
        if (started && Build.VERSION.SDK_INT >= 33
            && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            && !getPreferences(MODE_PRIVATE).getBoolean("askedForNotifications", false)) {
            getPreferences(MODE_PRIVATE).edit().putBoolean("askedForNotifications", true).apply();
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, NOTIFICATIONS);
        }
    }

    private void notifyRecordingRequest(String result) {
        app.evaluateJavascript("window.onRecordingRequest(" + org.json.JSONObject.quote(result) + ")", null);
    }

    private static final class LocalAppClient extends WebViewClient {
        private static final String POLICY = "default-src 'none'; script-src 'self'; "
            + "style-src 'self'; img-src https://tile.openstreetmap.org; "
            + "base-uri 'none'; object-src 'none'; form-action 'none'; frame-src 'none'";

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            Uri url = request.getUrl();
            if (isAppUrl(url)) return false;
            if (request.isForMainFrame() && "https".equals(url.getScheme()) && "www.openstreetmap.org".equals(url.getHost())) {
                try {
                    view.getContext().startActivity(new Intent(Intent.ACTION_VIEW, url));
                } catch (ActivityNotFoundException ignored) {
                    Toast.makeText(view.getContext(), "No browser available.", Toast.LENGTH_SHORT).show();
                }
            }
            return true;
        }

        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
            Uri url = request.getUrl();
            if (!isAppUrl(url)) return null;
            String path = url.getPath();
            String mime;
            if ("/".equals(path) || "/index.html".equals(path)) {
                path = "/index.html";
                mime = "text/html";
            } else if ("/style.css".equals(path)) {
                mime = "text/css";
            } else if ("/app.js".equals(path) || "/achievement.js".equals(path)) {
                mime = "text/javascript";
            } else {
                return missing();
            }
            try {
                return new WebResourceResponse(mime, "UTF-8", 200, "OK", Collections.singletonMap("Content-Security-Policy", POLICY),
                    view.getContext().getAssets().open(path.substring(1)));
            } catch (IOException error) {
                return missing();
            }
        }

        private static WebResourceResponse missing() {
            return new WebResourceResponse("text/plain", "UTF-8", 404, "Not Found",
                Collections.emptyMap(), new ByteArrayInputStream(new byte[0]));
        }

        private static boolean isAppUrl(Uri url) {
            return "https".equals(url.getScheme()) && HOST.equals(url.getHost()) && url.getPort() == -1;
        }
    }

    private final class AndroidActions {
        @JavascriptInterface
        public boolean supportsHeartRateImport() {
            return healthConnectAvailable();
        }

        @JavascriptInterface
        public void importHeartRate(String windows) {
            runOnUiThread(() -> requestHealthImport(windows));
        }

        @JavascriptInterface
        public void connectHeartRateDevice() {
            runOnUiThread(MainActivity.this::requestHeartRatePicker);
        }

        @JavascriptInterface
        public void disconnectHeartRateDevice() {
            runOnUiThread(HeartRateMonitor.INSTANCE::disconnect);
        }

        @JavascriptInterface
        public String readHeartRate() {
            return HeartRateMonitor.INSTANCE.readSnapshot();
        }

        @JavascriptInterface
        public void startRecording() {
            runOnUiThread(MainActivity.this::startRecording);
        }

        @JavascriptInterface
        public void pauseRecording() {
            RunRecordingService.pauseRecording(getApplicationContext());
        }

        @JavascriptInterface
        public void clearRecording() {
            RunRecordingService.clearRecording();
        }

        @JavascriptInterface
        public String readRecordingEvents(int offset) {
            return RunRecordingService.readEvents(offset);
        }

        @JavascriptInterface
        public void openLocationSettings() {
            runOnUiThread(() -> {
                Uri app = Uri.fromParts("package", getPackageName(), null);
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app));
            });
        }

        @JavascriptInterface
        public void exportGpx(String filename, String content) {
            runOnUiThread(() -> openFilePicker(filename, "application/gpx+xml",
                content.getBytes(StandardCharsets.UTF_8), "Route saved."));
        }

        @JavascriptInterface
        public void sendCard(String filename, String encoded, boolean share) {
            if (encoded == null || encoded.length() > 2_500_000 || !encoded.startsWith("iVBORw0KGgo")) return;
            byte[] image;
            try {
                image = Base64.decode(encoded, Base64.NO_WRAP);
            } catch (IllegalArgumentException error) {
                return;
            }
            runOnUiThread(() -> {
                if (share) shareCard(image);
                else openFilePicker(filename, "image/png", image, "Achievement card saved.");
            });
        }
    }

    private void openFilePicker(String filename, String mime, byte[] body, String success) {
        if (pendingExport != null) return;
        Intent picker = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        picker.addCategory(Intent.CATEGORY_OPENABLE);
        picker.setType(mime);
        picker.putExtra(Intent.EXTRA_TITLE, filename);
        pendingExport = body;
        exportSuccess = success;
        try {
            startActivityForResult(picker, SAVE_FILE);
        } catch (ActivityNotFoundException error) {
            pendingExport = null;
            Toast.makeText(this, "No file picker available.", Toast.LENGTH_SHORT).show();
        }
    }

    private void shareCard(byte[] image) {
        File folder = new File(getCacheDir(), "cards");
        if (!folder.isDirectory() && !folder.mkdirs()) {
            Toast.makeText(this, "Could not prepare the image. Try saving it instead.", Toast.LENGTH_LONG).show();
            return;
        }
        File[] previousCards = folder.listFiles();
        if (previousCards != null) {
            long cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000L;
            for (File card : previousCards) {
                if (card.lastModified() < cutoff) card.delete();
            }
        }
        File card = new File(folder, "card-" + UUID.randomUUID() + ".png");
        try (FileOutputStream stream = new FileOutputStream(card)) {
            stream.write(image);
        } catch (IOException error) {
            Toast.makeText(this, "Could not prepare the image. Try saving it instead.", Toast.LENGTH_LONG).show();
            return;
        }
        Uri uri = new Uri.Builder().scheme("content").authority(getPackageName() + ".cards")
            .appendPath(card.getName()).build();
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("image/png");
        send.putExtra(Intent.EXTRA_STREAM, uri);
        send.setClipData(ClipData.newUri(getContentResolver(), "Mileline achievement card", uri));
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(Intent.createChooser(send, "Share achievement card"));
        } catch (ActivityNotFoundException error) {
            Toast.makeText(this, "No sharing apps are available.", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != SAVE_FILE) return;
        byte[] body = pendingExport;
        pendingExport = null;
        if (result != RESULT_OK || data == null || data.getData() == null || body == null) return;
        try (OutputStream file = getContentResolver().openOutputStream(data.getData())) {
            if (file == null) throw new IOException("Unable to open file");
            file.write(body);
            Toast.makeText(this, exportSuccess, Toast.LENGTH_SHORT).show();
        } catch (IOException | SecurityException error) {
            Toast.makeText(this, "Could not save the file.", Toast.LENGTH_LONG).show();
        }
    }
}
