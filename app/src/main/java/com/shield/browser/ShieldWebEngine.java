package com.shield.browser;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.DownloadManager;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.provider.MediaStore;
import android.util.Base64;
import android.view.MotionEvent;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.MimeTypeMap;
import android.webkit.URLUtil;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class ShieldWebEngine {

    public interface Callback {
        void onStatus(String message);
        void onUrlChanged(String url, boolean isRelaxed);
        void onEnterFullscreen(View customView, WebChromeClient.CustomViewCallback callback);
        void onExitFullscreen();
        void onZapperExit();
    }

    private static class BlobSession {
        String fileName;
        Uri mediaUri;
        File legacyFile;
        OutputStream out;
    }

    private static final String[] AD_DOMAINS = {
        "doubleclick.net", "googlesyndication.com", "adnxs.com", "popads.net",
        "popcash.net", "propellerads.com", "onclickads.net", "exoclick.com",
        "juicyads.com", "trafficjunky.net", "adsterra.com", "tsyndicate.com",
        "hilltopads.net", "clickadu.com", "galaksion.com"
    };

    private static final String[] SHOPPING_TRAPS = {
        "shp.ee", "s.shopee.", "shopee.co.th/universal-link", "c.lazada.", "s.lazada."
    };

    private static final Set<String> BAD_EXT = new HashSet<>(Arrays.asList(
        "apk", "dex", "exe", "sh", "bin", "html", "htm", "msi", "bat", "vbs", "jar"
    ));

    private final Activity activity;
    private final WebView webView;
    private final Callback callback;
    private final SharedPreferences prefs;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();
    private final Map<String, BlobSession> blobMap = new HashMap<>();
    private final Set<String> relaxedHosts = Collections.synchronizedSet(new HashSet<>());
    private final String sessionToken = UUID.randomUUID().toString();

    private volatile String currentMainHost = "";
    private volatile long lastTouchTime = 0L;
    private volatile boolean seekConfirmed = false;
    private int blockedCount = 0;

    @SuppressLint({"SetJavaScriptEnabled", "ClickableViewAccessibility"})
    public ShieldWebEngine(Activity activity, WebView webView, Callback callback) {
        this.activity = activity;
        this.webView = webView;
        this.callback = callback;
        this.prefs = activity.getSharedPreferences("shield_prefs", Context.MODE_PRIVATE);
        this.relaxedHosts.addAll(prefs.getStringSet("relaxed_hosts", new HashSet<>()));

        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setSupportMultipleWindows(true);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        String ua = s.getUserAgentString();
        if (ua != null) {
            s.setUserAgentString(ua.replace("; wv", ""));
        }

        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(webView, true);

        webView.setOnTouchListener((v, ev) -> {
            if (ev.getAction() == MotionEvent.ACTION_DOWN || ev.getAction() == MotionEvent.ACTION_UP) {
                lastTouchTime = System.currentTimeMillis();
            }
            return false;
        });

        setupBridgeAndScripts();
        setupClients();
        setupDownloadPipeline();
    }

    private void setupBridgeAndScripts() {
        Set<String> allOrigins = Collections.singleton("*");
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(webView, "ShieldBridge", allOrigins,
                (view, message, sourceOrigin, isMainFrame, replyProxy) -> {
                    String raw = message.getData();
                    if (raw == null) return;
                    handleJsMessage(raw, isMainFrame, replyProxy);
                });
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            String script = loadAssetScript().replace("__SHIELD_SESSION_TOKEN__", sessionToken);
            if (!script.isEmpty()) {
                WebViewCompat.addDocumentStartJavaScript(webView, script, allOrigins);
            }
        }
    }

    private String loadAssetScript() {
        try (InputStream in = activity.getAssets().open("shield.js")) {
            byte[] buf = new byte[in.available()];
            int read = in.read(buf);
            return read > 0 ? new String(buf, 0, read, StandardCharsets.UTF_8) : "";
        } catch (Exception e) {
            return "";
        }
    }

    private void handleJsMessage(String raw, boolean isMainFrame, androidx.webkit.JavaScriptReplyProxy reply) {
        try {
            JSONObject obj = new JSONObject(raw);
            if (!sessionToken.equals(obj.optString("token"))) return;
            String type = obj.optString("type");
            String host = obj.optString("host", "local");
            JSONObject data = obj.optJSONObject("data");
            if (data == null) data = new JSONObject();

            switch (type) {
                case "INIT": {
                    String saved = prefs.getString("zap_" + host, "[]");
                    JSONObject resp = new JSONObject();
                    resp.put("cmd", "APPLY_ZAPS");
                    resp.put("selectors", new JSONArray(saved));
                    reply.postMessage(resp.toString());
                    break;
                }
                case "SAVE_ZAPS": {
                    if (!isMainFrame) return;
                    JSONArray arr = data.optJSONArray("selectors");
                    prefs.edit().putString("zap_" + host, arr != null ? arr.toString() : "[]").apply();
                    break;
                }
                case "ZAP_EXIT":
                    if (isMainFrame) mainHandler.post(callback::onZapperExit);
                    break;
                case "STATUS":
                    postStatus(data.optString("msg"));
                    break;
                case "VIDEO_SEEKED":
                    seekConfirmed = true;
                    postStatus(data.optString("msg"));
                    break;
                case "BLOB_START": {
                    boolean recentTap = (System.currentTimeMillis() - lastTouchTime) <= 15000L;
                    if (!isMainFrame && !recentTap) {
                        postStatus("\u0E1A\u0E25\u0E47\u0E2D\u0E01\u0E01\u0E32\u0E23\u0E41\u0E2D\u0E1A\u0E22\u0E31\u0E14\u0E44\u0E1F\u0E25\u0E4C\u0E2D\u0E31\u0E15\u0E42\u0E19\u0E21\u0E31\u0E15\u0E34");
                        return;
                    }
                    String id = data.optString("id");
                    String name = data.optString("name", "media_download");
                    String mime = data.optString("mime", "video/mp4");
                    ioExecutor.execute(() -> openBlobSession(id, name, mime));
                    break;
                }
                case "BLOB_CHUNK": {
                    String id = data.optString("id");
                    String b64 = data.optString("b64");
                    int pct = data.optInt("pct", 0);
                    ioExecutor.execute(() -> writeBlobChunk(id, b64, pct));
                    break;
                }
                case "BLOB_END": {
                    String id = data.optString("id");
                    ioExecutor.execute(() -> closeBlobSession(id));
                    break;
                }
            }
        } catch (Exception ignored) {}
    }

    private void openBlobSession(String id, String rawName, String mime) {
        String clean = sanitizeFileName(rawName, mime);
        if (clean == null) {
            postStatus("\u0E2A\u0E01\u0E31\u0E14\u0E01\u0E31\u0E49\u0E19\u0E44\u0E1F\u0E25\u0E4C\u0E2D\u0E31\u0E19\u0E15\u0E23\u0E32\u0E22: " + rawName);
            return;
        }
        try {
            BlobSession bs = new BlobSession();
            bs.fileName = clean;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentResolver cr = activity.getContentResolver();
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.MediaColumns.DISPLAY_NAME, clean);
                cv.put(MediaStore.MediaColumns.MIME_TYPE, mime);
                cv.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                cv.put(MediaStore.MediaColumns.IS_PENDING, 1);
                bs.mediaUri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (bs.mediaUri != null) bs.out = cr.openOutputStream(bs.mediaUri);
            } else {
                File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                if (!dir.exists()) dir.mkdirs();
                bs.legacyFile = new File(dir, clean);
                bs.out = new FileOutputStream(bs.legacyFile);
            }
            if (bs.out != null) blobMap.put(id, bs);
        } catch (Exception e) {
            postStatus("\u0E40\u0E1B\u0E34\u0E14\u0E44\u0E1F\u0E25\u0E4C\u0E44\u0E21\u0E48\u0E2A\u0E33\u0E40\u0E23\u0E47\u0E08: " + e.getMessage());
        }
    }

    private void writeBlobChunk(String id, String b64, int pct) {
        BlobSession bs = blobMap.get(id);
        if (bs == null || bs.out == null) return;
        try {
            byte[] bytes = Base64.decode(b64, Base64.DEFAULT);
            bs.out.write(bytes);
            postStatus("\u0E01\u0E33\u0E25\u0E31\u0E07\u0E23\u0E27\u0E21\u0E44\u0E1F\u0E25\u0E4C\u0E25\u0E07\u0E40\u0E04\u0E23\u0E37\u0E48\u0E2D\u0E07... " + pct + "%");
        } catch (Exception ignored) {}
    }

    private void closeBlobSession(String id) {
        BlobSession bs = blobMap.remove(id);
        if (bs == null) return;
        try {
            if (bs.out != null) {
                bs.out.flush();
                bs.out.close();
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && bs.mediaUri != null) {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.MediaColumns.IS_PENDING, 0);
                activity.getContentResolver().update(bs.mediaUri, cv, null, null);
            } else if (bs.legacyFile != null) {
                MediaScannerConnection.scanFile(activity, new String[]{bs.legacyFile.getAbsolutePath()}, null, null);
            }
            postStatus("\u0E1A\u0E31\u0E19\u0E17\u0E36\u0E01\u0E44\u0E1F\u0E25\u0E4C\u0E40\u0E2A\u0E23\u0E47\u0E08\u0E41\u0E25\u0E49\u0E27: " + bs.fileName);
        } catch (Exception ignored) {}
    }

    private void setupClients() {
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                Uri uri = req.getUrl();
                String scheme = uri.getScheme() != null ? uri.getScheme().toLowerCase(Locale.ROOT) : "";
                if (!"https".equals(scheme) && !"http".equals(scheme)) {
                    blockedCount++;
                    postStatus("\u0E1A\u0E25\u0E47\u0E2D\u0E01\u0E01\u0E32\u0E23\u0E40\u0E14\u0E49\u0E07\u0E40\u0E02\u0E49\u0E32\u0E41\u0E2D\u0E1B\u0E20\u0E32\u0E22\u0E19\u0E2D\u0E01\u0E41\u0E25\u0E49\u0E27");
                    return true;
                }
                String urlStr = uri.toString().toLowerCase(Locale.ROOT);
                if (!relaxedHosts.contains(currentMainHost)) {
                    for (String trap : SHOPPING_TRAPS) {
                        if (urlStr.contains(trap) && !currentMainHost.contains("shopee") && !currentMainHost.contains("lazada")) {
                            blockedCount++;
                            postStatus("\u0E2A\u0E01\u0E31\u0E14\u0E25\u0E34\u0E07\u0E01\u0E4C\u0E1E\u0E32\u0E40\u0E02\u0E49\u0E32\u0E40\u0E27\u0E47\u0E1A\u0E0A\u0E2D\u0E1B\u0E1B\u0E34\u0E49\u0E07\u0E41\u0E25\u0E49\u0E27");
                            return true;
                        }
                    }
                }
                return false;
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                Uri u = Uri.parse(url);
                currentMainHost = u.getHost() != null ? u.getHost().toLowerCase(Locale.ROOT) : "";
                callback.onUrlChanged(url, relaxedHosts.contains(currentMainHost));
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
                if (relaxedHosts.contains(currentMainHost)) return null;
                String url = req.getUrl().toString().toLowerCase(Locale.ROOT);
                for (String ad : AD_DOMAINS) {
                    if (url.contains(ad)) {
                        blockedCount++;
                        Map<String, String> headers = new HashMap<>();
                        headers.put("Access-Control-Allow-Origin", "*");
                        if (url.contains("vast") || url.contains("vmap") || url.endsWith(".xml")) {
                            byte[] xml = "<VAST version=\"3.0\"/>".getBytes(StandardCharsets.UTF_8);
                            return new WebResourceResponse("application/xml", "UTF-8", 200, "OK", headers, new ByteArrayInputStream(xml));
                        }
                        byte[] empty = "/*shield*/".getBytes(StandardCharsets.UTF_8);
                        return new WebResourceResponse("application/javascript", "UTF-8", 200, "OK", headers, new ByteArrayInputStream(empty));
                    }
                }
                return null;
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @SuppressLint("SetJavaScriptEnabled")
            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture, Message resultMsg) {
                blockedCount++;
                postStatus("\u0E02\u0E31\u0E07\u0E1B\u0E4A\u0E2D\u0E1B\u0E2D\u0E31\u0E1B\u0E25\u0E07\u0E2B\u0E25\u0E38\u0E21\u0E14\u0E33 (" + blockedCount + ")");
                final WebView sink = new WebView(activity);
                sink.getSettings().setJavaScriptEnabled(true);
                sink.getSettings().setMediaPlaybackRequiresUserGesture(true);
                sink.setWebViewClient(new WebViewClient() {
                    @Override
                    public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                        String sc = r.getUrl().getScheme();
                        return sc == null || (!"https".equalsIgnoreCase(sc) && !"http".equalsIgnoreCase(sc));
                    }
                });
                WebView.WebViewTransport transport = (WebView.WebViewTransport) resultMsg.obj;
                transport.setWebView(sink);
                resultMsg.sendToTarget();
                mainHandler.postDelayed(() -> {
                    try {
                        sink.stopLoading();
                        sink.loadUrl("about:blank");
                        sink.destroy();
                    } catch (Exception ignored) {}
                }, 4000L);
                return true;
            }

            @Override
            public void onShowCustomView(View view, CustomViewCallback cb) {
                callback.onEnterFullscreen(view, cb);
            }

            @Override
            public void onHideCustomView() {
                callback.onExitFullscreen();
            }
        });
    }

    private void setupDownloadPipeline() {
        webView.setDownloadListener((url, userAgent, contentDisposition, mimeType, contentLength) -> {
            if (url == null) return;
            String guessed = URLUtil.guessFileName(url, contentDisposition, mimeType);
            String cleanName = sanitizeFileName(guessed, mimeType);
            if (cleanName == null) {
                postStatus("\u0E2A\u0E01\u0E31\u0E14\u0E01\u0E31\u0E49\u0E19\u0E44\u0E1F\u0E25\u0E4C\u0E2D\u0E31\u0E19\u0E15\u0E23\u0E32\u0E22: " + guessed);
                return;
            }
            if (url.startsWith("blob:") || url.startsWith("data:")) {
                lastTouchTime = System.currentTimeMillis();
                evalCmd("BLOB", "'" + escapeJs(url) + "'", "'" + escapeJs(cleanName) + "'");
                return;
            }
            if (!url.startsWith("https://") && !url.startsWith("http://")) return;
            try {
                DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url));
                String cookie = CookieManager.getInstance().getCookie(url);
                if (cookie != null) req.addRequestHeader("Cookie", cookie);
                if (userAgent != null) req.addRequestHeader("User-Agent", userAgent);
                String ref = webView.getUrl();
                if (ref != null) req.addRequestHeader("Referer", ref);
                if (mimeType != null && !mimeType.isEmpty()) req.setMimeType(mimeType);
                req.setTitle(cleanName);
                req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, cleanName);
                DownloadManager dm = (DownloadManager) activity.getSystemService(Context.DOWNLOAD_SERVICE);
                if (dm != null) {
                    dm.enqueue(req);
                    postStatus("\u0E01\u0E33\u0E25\u0E31\u0E07\u0E14\u0E32\u0E27\u0E19\u0E4C\u0E42\u0E2B\u0E25\u0E14: " + cleanName);
                }
            } catch (Exception e) {
                postStatus("\u0E2A\u0E48\u0E07\u0E14\u0E32\u0E27\u0E19\u0E4C\u0E42\u0E2B\u0E25\u0E14\u0E44\u0E21\u0E48\u0E2A\u0E33\u0E40\u0E23\u0E47\u0E08: " + e.getMessage());
            }
        });
    }

    private String sanitizeFileName(String raw, String mime) {
        if (mime != null) {
            String m = mime.toLowerCase(Locale.ROOT);
            if (m.contains("android.package-archive") || m.contains("text/html")) return null;
        }
        String name = (raw != null ? raw : "media_download").replace("\\", "/");
        int slash = name.lastIndexOf('/');
        if (slash >= 0) name = name.substring(slash + 1);
        name = name.replace("..", "").replaceAll("[^a-zA-Z0-9._\\-() ]", "_").trim();
        if (name.isEmpty()) name = "media_" + System.currentTimeMillis();

        int dot = name.lastIndexOf('.');
        String ext = dot >= 0 ? name.substring(dot + 1).toLowerCase(Locale.ROOT) : "";
        if (BAD_EXT.contains(ext)) return null;
        if (ext.isEmpty() && mime != null) {
            String mapped = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime);
            if (mapped != null && !BAD_EXT.contains(mapped.toLowerCase(Locale.ROOT))) {
                name = name + "." + mapped;
            } else if (mime.contains("video")) {
                name = name + ".mp4";
            } else if (mime.contains("audio")) {
                name = name + ".mp3";
            }
        }
        return name;
    }

    private String escapeJs(String s) {
        return s.replace("\\", "\\\\").replace("'", "\\'");
    }

    private void evalCmd(String cmd, String arg1, String arg2) {
        String js = "window.__shieldCmd && window.__shieldCmd('" + sessionToken + "','" + cmd + "'," + arg1 + "," + arg2 + ");";
        webView.evaluateJavascript(js, null);
    }

    public void loadInputUrl(String input) {
        if (input == null || input.trim().isEmpty()) return;
        String q = input.trim();
        String target;
        if (q.startsWith("https://") || q.startsWith("http://")) {
            target = q.replaceFirst("^http://", "https://");
        } else if (q.contains(".") && !q.contains(" ")) {
            target = "https://" + q;
        } else {
            try {
                target = "https://www.google.com/search?q=" + URLEncoder.encode(q, "UTF-8");
            } catch (Exception e) {
                target = "https://www.google.com";
            }
        }
        lastTouchTime = System.currentTimeMillis();
        webView.loadUrl(target);
    }

    public void toggleZapper(boolean enable) {
        evalCmd("ZAP", enable ? "true" : "false", "null");
    }

    public void seekVideo(int deltaSeconds) {
        seekConfirmed = false;
        evalCmd("SEEK", String.valueOf(deltaSeconds), "null");
        mainHandler.postDelayed(() -> {
            if (!seekConfirmed) {
                postStatus("\u0E44\u0E21\u0E48\u0E1E\u0E1A\u0E27\u0E34\u0E14\u0E35\u0E42\u0E2D \u0E2B\u0E23\u0E37\u0E2D\u0E40\u0E27\u0E47\u0E1A\u0E25\u0E47\u0E2D\u0E01\u0E40\u0E04\u0E23\u0E37\u0E48\u0E2D\u0E07\u0E40\u0E25\u0E48\u0E19");
            }
        }, 900L);
    }

    public boolean toggleRelaxedForCurrentHost() {
        if (currentMainHost.isEmpty()) return false;
        boolean nowRelaxed;
        if (relaxedHosts.contains(currentMainHost)) {
            relaxedHosts.remove(currentMainHost);
            nowRelaxed = false;
        } else {
            relaxedHosts.add(currentMainHost);
            nowRelaxed = true;
        }
        prefs.edit().putStringSet("relaxed_hosts", new HashSet<>(relaxedHosts)).apply();
        webView.reload();
        return nowRelaxed;
    }

    public void clearJunkSafely() {
        webView.clearCache(true);
        webView.clearHistory();
        postStatus("\u0E25\u0E49\u0E32\u0E07\u0E41\u0E04\u0E0A\u0E02\u0E22\u0E30\u0E41\u0E25\u0E49\u0E27 (\u0E40\u0E01\u0E47\u0E1A\u0E04\u0E48\u0E32\u0E0B\u0E48\u0E2D\u0E19\u0E1B\u0E49\u0E32\u0E22\u0E44\u0E27\u0E49)");
    }

    private void postStatus(String msg) {
        if (msg == null || msg.isEmpty()) return;
        mainHandler.post(() -> callback.onStatus(msg));
    }

    public void destroy() {
        ioExecutor.shutdownNow();
        webView.destroy();
    }
}