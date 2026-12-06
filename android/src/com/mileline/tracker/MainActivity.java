package com.mileline.tracker;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.WindowInsets;
import android.view.WindowManager;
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
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;

public final class MainActivity extends Activity {
    private static final String HOST = "appassets.androidplatform.net";
    private static final String ORIGIN = "https://" + HOST;
    private static final int LOCATION = 1;
    private static final int SAVE_GPX = 2;
    private static final int BACKGROUND = Color.rgb(21, 19, 17);

    private GeolocationPermissions.Callback locationRequest;
    private String pendingGpx;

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

        WebView app = new WebView(this);
        app.setBackgroundColor(BACKGROUND);
        WebSettings settings = app.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setGeolocationEnabled(true);
        settings.setUserAgentString(settings.getUserAgentString() + " Mileline/1.2.0");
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
                requestPermissions(new String[]{
                    Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION
                }, LOCATION);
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

    @Override
    public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request == LOCATION && locationRequest != null) {
            var callback = locationRequest;
            locationRequest = null;
            callback.invoke(ORIGIN, hasPreciseLocation(), false);
        }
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
            } else if ("/app.js".equals(path)) {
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
        public void keepScreenOn(boolean keepOn) {
            runOnUiThread(() -> {
                if (keepOn) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            });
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
            runOnUiThread(() -> {
                if (pendingGpx != null) return;
                Intent picker = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                picker.addCategory(Intent.CATEGORY_OPENABLE);
                picker.setType("application/gpx+xml");
                picker.putExtra(Intent.EXTRA_TITLE, filename);
                pendingGpx = content;
                try {
                    startActivityForResult(picker, SAVE_GPX);
                } catch (ActivityNotFoundException error) {
                    pendingGpx = null;
                    Toast.makeText(MainActivity.this, "No file picker available.", Toast.LENGTH_SHORT).show();
                }
            });
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != SAVE_GPX) return;
        String content = pendingGpx;
        pendingGpx = null;
        if (result != RESULT_OK || data == null || data.getData() == null || content == null) return;
        try (OutputStream file = getContentResolver().openOutputStream(data.getData())) {
            if (file == null) throw new IOException("Unable to open file");
            file.write(content.getBytes(StandardCharsets.UTF_8));
            Toast.makeText(this, "Route saved.", Toast.LENGTH_SHORT).show();
        } catch (IOException | SecurityException error) {
            Toast.makeText(this, "Could not save the route.", Toast.LENGTH_LONG).show();
        }
    }
}
