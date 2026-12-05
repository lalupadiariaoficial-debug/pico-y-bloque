package com.picoybloque.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.DisplayCutout;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;
import android.window.OnBackInvokedDispatcher;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * Pico y Bloque: el juego va dentro de la app (assets/www) y funciona sin conexión.
 * Al abrirse, comprueba en UPDATE_URL si hay una versión más nueva (version.json),
 * la descarga en segundo plano y la usa a partir de ese momento.
 * El juego se sirve siempre desde la misma dirección interna, así que las partidas
 * guardadas se conservan entre versiones.
 */
public class MainActivity extends Activity {
    private static final String HOST = "appassets.androidplatform.net";
    private static final String START = "https://" + HOST + "/index.html";

    private WebView web;
    private File wwwDir;
    private volatile boolean useDownloaded;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (Build.VERSION.SDK_INT >= 28) {
            getWindow().getAttributes().layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }

        // Elegir versión: la descargada solo si es más nueva que la que trae el APK.
        wwwDir = new File(getFilesDir(), "www");
        int bundled = bundledVersion();
        int downloaded = readVersion(new File(wwwDir, "version.json"));
        if (downloaded > bundled && new File(wwwDir, "index.html").exists()) {
            useDownloaded = true;
        } else if (wwwDir.exists()) {
            deleteDir(wwwDir);
        }

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xff070914);
        web = new WebView(this);
        root.addView(web, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        setContentView(root);

        // Dejar libre la zona de la cámara frontal (notch).
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets c = insets.getInsets(WindowInsets.Type.displayCutout());
                v.setPadding(c.left, c.top, c.right, c.bottom);
            } else if (Build.VERSION.SDK_INT >= 28) {
                DisplayCutout d = insets.getDisplayCutout();
                if (d != null) v.setPadding(d.getSafeInsetLeft(), d.getSafeInsetTop(),
                        d.getSafeInsetRight(), d.getSafeInsetBottom());
            }
            return insets;
        });

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setTextZoom(100);
        web.setBackgroundColor(0xff070914);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
                Uri u = req.getUrl();
                if (!HOST.equals(u.getHost())) return null;
                String path = u.getPath();
                if (path == null || path.isEmpty() || path.equals("/")) path = "/index.html";
                if (path.contains("..")) return notFound();
                try {
                    String mime = mime(path);
                    WebResourceResponse res = new WebResourceResponse(mime,
                            mime.startsWith("text/") || mime.endsWith("json") || mime.endsWith("javascript") ? "utf-8" : null,
                            openFile(path.substring(1)));
                    Map<String, String> h = new HashMap<>();
                    h.put("Cache-Control", "no-cache");
                    res.setResponseHeaders(h);
                    return res;
                } catch (IOException e) {
                    return notFound();
                }
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                Uri u = req.getUrl();
                if (HOST.equals(u.getHost())) return false;
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, u));
                } catch (Exception ignored) {
                }
                return true;
            }
        });

        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::handleBack);
        }

        web.loadUrl(START);
        hideBars();
        checkUpdate();
    }

    /* ---------- Botón atrás: el juego decide (pausa, cerrar menús); en el título sale ---------- */
    private void handleBack() {
        web.evaluateJavascript("(window.androidBack&&window.androidBack())?'1':'0'", v -> {
            if (!"\"1\"".equals(v)) finish();
        });
    }

    @SuppressWarnings("deprecation")
    @Override
    public void onBackPressed() {
        handleBack();
    }

    /* ---------- Ciclo de vida ---------- */
    @Override
    protected void onPause() {
        if (web != null) {
            web.evaluateJavascript("window.androidPause&&window.androidPause()", null);
            web.onPause();
        }
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (web != null) web.onResume();
        hideBars();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideBars();
    }

    @Override
    protected void onDestroy() {
        if (web != null) {
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }

    @SuppressWarnings("deprecation")
    private void hideBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                c.hide(WindowInsets.Type.systemBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        }
    }

    /* ---------- Archivos del juego ---------- */
    private InputStream openFile(String rel) throws IOException {
        if (useDownloaded) {
            File f = new File(wwwDir, rel);
            if (f.isFile()) return new FileInputStream(f);
        }
        return getAssets().open("www/" + rel);
    }

    private static WebResourceResponse notFound() {
        return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", null,
                new ByteArrayInputStream(new byte[0]));
    }

    private static String mime(String path) {
        String p = path.toLowerCase();
        if (p.endsWith(".html")) return "text/html";
        if (p.endsWith(".js")) return "application/javascript";
        if (p.endsWith(".json")) return "application/json";
        if (p.endsWith(".css")) return "text/css";
        if (p.endsWith(".png")) return "image/png";
        if (p.endsWith(".webp")) return "image/webp";
        if (p.endsWith(".svg")) return "image/svg+xml";
        if (p.endsWith(".mp3")) return "audio/mpeg";
        if (p.endsWith(".ogg")) return "audio/ogg";
        return "application/octet-stream";
    }

    private int bundledVersion() {
        try (InputStream in = getAssets().open("www/version.json")) {
            return new JSONObject(new String(readAll(in), StandardCharsets.UTF_8)).optInt("version", 0);
        } catch (Exception e) {
            return 0;
        }
    }

    private static int readVersion(File f) {
        if (!f.isFile()) return 0;
        try (InputStream in = new FileInputStream(f)) {
            return new JSONObject(new String(readAll(in), StandardCharsets.UTF_8)).optInt("version", 0);
        } catch (Exception e) {
            return 0;
        }
    }

    /* ---------- Actualizaciones ---------- */
    private void checkUpdate() {
        final String base = BuildConfig.UPDATE_URL;
        if (base.isEmpty() || base.contains("USUARIO")) return;
        new Thread(() -> {
            File tmp = new File(getFilesDir(), "www_new");
            try {
                long t = System.currentTimeMillis();
                JSONObject info = new JSONObject(new String(
                        httpGet(base + "version.json?t=" + t), StandardCharsets.UTF_8));
                int remote = info.getInt("version");
                int current = Math.max(bundledVersion(), readVersion(new File(wwwDir, "version.json")));
                if (remote <= current) return;
                if (BuildConfig.VERSION_CODE < info.optInt("minApk", 1)) {
                    runOnUiThread(() -> Toast.makeText(this,
                            "Hay una versión nueva que necesita instalar la app otra vez.",
                            Toast.LENGTH_LONG).show());
                    return;
                }
                JSONArray files = info.optJSONArray("files");
                if (files == null) files = new JSONArray().put("index.html");

                deleteDir(tmp);
                if (!tmp.mkdirs()) throw new IOException("mkdir");
                for (int i = 0; i < files.length(); i++) {
                    String name = files.getString(i);
                    if (name.isEmpty() || name.startsWith("/") || name.contains("..")) continue;
                    File out = new File(tmp, name);
                    File parent = out.getParentFile();
                    if (parent != null) parent.mkdirs();
                    byte[] data = httpGet(base + Uri.encode(name, "/") + "?v=" + remote + "&t=" + t);
                    try (OutputStream os = new FileOutputStream(out)) {
                        os.write(data);
                    }
                }
                // Comprobar que el juego descargado está completo antes de usarlo.
                File idx = new File(tmp, "index.html");
                if (!idx.isFile() || idx.length() < 1000 || !endsWithHtml(idx)) throw new IOException("incompleto");
                try (OutputStream os = new FileOutputStream(new File(tmp, "version.json"))) {
                    os.write(info.toString().getBytes(StandardCharsets.UTF_8));
                }
                File old = new File(getFilesDir(), "www_old");
                deleteDir(old);
                if (wwwDir.exists() && !wwwDir.renameTo(old)) throw new IOException("rename");
                if (!tmp.renameTo(wwwDir)) {
                    old.renameTo(wwwDir);
                    throw new IOException("rename");
                }
                deleteDir(old);
                runOnUiThread(this::offerReload);
            } catch (Exception e) {
                // Sin conexión o descarga fallida: se sigue jugando con la versión actual.
                deleteDir(tmp);
            }
        }).start();
    }

    private void offerReload() {
        if (isFinishing() || isDestroyed() || web == null) return;
        new AlertDialog.Builder(this)
                .setTitle("Nueva versión disponible")
                .setMessage("Se ha descargado una versión nueva de Pico y Bloque. ¿Quieres cargarla ahora? Tu progreso está guardado.")
                .setPositiveButton("Cargar ahora", (d, w) -> {
                    if (web == null) return;
                    web.evaluateJavascript("window.androidPause&&window.androidPause()", v -> {
                        useDownloaded = true;
                        if (web != null) web.loadUrl(START);
                    });
                })
                .setNegativeButton("Más tarde", null)
                .show();
    }

    private static boolean endsWithHtml(File f) throws IOException {
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
            long n = Math.min(64, r.length());
            byte[] b = new byte[(int) n];
            r.seek(r.length() - n);
            r.readFully(b);
            return new String(b, StandardCharsets.UTF_8).contains("</html>");
        }
    }

    private static byte[] httpGet(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(8000);
            c.setReadTimeout(20000);
            c.setUseCaches(false);
            c.setRequestProperty("Cache-Control", "no-cache");
            if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
            try (InputStream in = c.getInputStream()) {
                return readAll(in);
            }
        } finally {
            c.disconnect();
        }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        return bo.toByteArray();
    }

    private static void deleteDir(File f) {
        if (f == null || !f.exists()) return;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteDir(k);
        f.delete();
    }
}
