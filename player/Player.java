package dev.base.player;

import android.app.Activity;
import android.net.Uri;
import android.os.Bundle;
import android.webkit.*;
import android.widget.TextView;
import java.io.*;
import java.net.URLConnection;
import java.util.Collections;
import org.json.JSONObject;

/** Standalone offline host. No Base installation, file access or JavaScript interface. */
public final class Player extends Activity {
    private static final String ORIGIN = "https://game.invalid/";
    private WebView web;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        try {
            String entry;
            try (DataInputStream in = new DataInputStream(getAssets().open("start.bin"))) {
                entry = in.readUTF();
            }
            web = new WebView(this);
            WebSettings settings = web.getSettings();
            settings.setJavaScriptEnabled(true);
            settings.setDomStorageEnabled(true);
            settings.setAllowFileAccess(false);
            settings.setAllowContentAccess(false);
            settings.setBlockNetworkLoads(true);
            web.setWebChromeClient(new WebChromeClient());
            web.setWebViewClient(new LocalClient(entry));
            setContentView(web);
            boolean script = entry.endsWith(".js") || entry.endsWith(".mjs");
            web.loadUrl(ORIGIN + (script ? "" : Uri.encode(entry,"/")));
        } catch (Exception e) {
            TextView error = new TextView(this);
            error.setText("Ошибка запуска · " + e);
            setContentView(error);
        }
    }

    private static String mime(String path) {
        String ext = path.substring(path.lastIndexOf('.') + 1);
        switch (ext) {
            case "": case "htm": case "html": return "text/html";
            case "mjs": case "js": return "text/javascript";
            case "wasm": return "application/wasm";
            case "json": return "application/json";
            case "glb": return "model/gltf-binary";
            case "gltf": return "model/gltf+json";
            case "woff": return "font/woff";
            case "woff2": return "font/woff2";
            case "css": return "text/css";
            case "svg": return "image/svg+xml";
            default:
                String value = URLConnection.guessContentTypeFromName(path);
                return value == null ? "application/octet-stream" : value;
        }
    }

    private final class LocalClient extends WebViewClient {
        private final String entry;
        private final String policy;
        LocalClient(String entry) {
            this.entry = entry;
            String wasm = "'wasm-unsafe-eval'";
            try {
                String v = WebView.getCurrentWebViewPackage().versionName;
                if (Integer.parseInt(v.split("\\.")[0]) < 97) wasm = "'unsafe-eval'";
            } catch (RuntimeException ignored) {}
            policy = "default-src 'self' data: blob:; script-src 'self' 'unsafe-inline' " + wasm +
                " blob:; style-src 'self' 'unsafe-inline'; frame-src 'none'; form-action 'none'; object-src 'none'";
        }
        @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest request) {
            return !request.getUrl().toString().startsWith(ORIGIN);
        }
        @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest request) {
            try {
                Uri uri = request.getUrl();
                if (!uri.toString().startsWith(ORIGIN)) throw new IOException();
                String path = uri.getPath().substring(1);
                for (String part : path.split("/")) {
                    if (part.equals("..") || part.contains("\\")) throw new IOException();
                }
                InputStream stream;
                if (path.isEmpty()) {
                    String html = "<!doctype html><meta charset=utf-8><script type=module>import " +
                        JSONObject.quote("/" + Uri.encode(entry,"/")) + "</script>";
                    stream = new ByteArrayInputStream(html.getBytes("UTF-8"));
                } else if (path.equals("__base/resources.js")) {
                    stream = getAssets().open("resources.js");
                } else if (path.equals("__base/bridge.js")) {
                    stream = getAssets().open("wasm.js");
                } else {
                    stream = Slice.open(getAssets().open("site/" + path),uri.getQueryParameter("__base_slice"));
                }
                return new WebResourceResponse(mime(path),null,200,"OK",
                    Collections.singletonMap("Content-Security-Policy",policy),stream);
            } catch (Exception e) {
                return new WebResourceResponse("text/plain","UTF-8",404,"Not found",null,null);
            }
        }
    }

    @Override protected void onPause() { if (web != null) web.onPause(); super.onPause(); }
    @Override protected void onResume() { super.onResume(); if (web != null) web.onResume(); }
    @Override protected void onDestroy() {
        if (web != null) {
            ((android.view.ViewGroup)web.getParent()).removeView(web);
            web.destroy();
        }
        super.onDestroy();
    }
}
