package com.tnaveenrohini.raagam;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Raagam: the UI lives in assets/index.html (WebView). This class does the work the
 * page cannot: calling the AI music APIs, saving MP3 files, playing them, storing keys.
 */
public class MainActivity extends Activity {

    private static final String ELEVEN_URL = "https://api.elevenlabs.io/v1/music?output_format=mp3_44100_128";
    private static final String MODELSLAB_URL = "https://modelslab.com/api/v6/voice/song_generator";

    private WebView web;
    private MediaPlayer mp;
    private SharedPreferences prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ExecutorService voiceWorker = Executors.newSingleThreadExecutor();
    private static final int PICK_VOICE = 41;
    private String pendingVoiceName = null;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("raagam", MODE_PRIVATE);
        getWindow().setStatusBarColor(0xFF7A1029);
        getWindow().setNavigationBarColor(0xFF1F060C);

        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        web.addJavascriptInterface(new Bridge(), "Android");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if ("file".equals(u.getScheme())) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception ignored) { }
                return true;
            }
        });
        handleConnect(getIntent());
        web.loadUrl("file:///android_asset/index.html");
        setContentView(web);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (handleConnect(intent)) js("window.onConnect&&window.onConnect()");
    }

    /** raagam://connect?u=https://xxxx.trycloudflare.com saves the server link, no typing. */
    private boolean handleConnect(Intent intent) {
        if (intent == null || intent.getData() == null) return false;
        Uri d = intent.getData();
        if (!"raagam".equals(d.getScheme())) return false;
        String u = d.getQueryParameter("u");
        if (u == null || !u.startsWith("https://")) return false;
        prefs.edit().putString("key_raagamurl", u).apply();
        return true;
    }

    @Override
    public void onBackPressed() {
        if (web.canGoBack()) web.goBack(); else super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        if (mp != null) { mp.release(); mp = null; }
        worker.shutdownNow();
        voiceWorker.shutdownNow();
        super.onDestroy();
    }

    // ---------- helpers ----------

    private void js(String code) {
        main.post(() -> { if (web != null) web.evaluateJavascript(code, null); });
    }

    private void callback(String fn, String id, JSONObject data) {
        js("window." + fn + "&&window." + fn + "(" + JSONObject.quote(id) + "," + JSONObject.quote(data.toString()) + ")");
    }

    private File songDir() {
        File d = new File(getFilesDir(), "songs");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    private static class Resp { int code; byte[] body; String text() { return new String(body, StandardCharsets.UTF_8); } }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        in.close();
        return out.toByteArray();
    }

    private static Resp http(String method, String url, String body, String hk, String hv) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(30000);
        c.setReadTimeout(420000);
        c.setRequestMethod(method);
        c.setRequestProperty("Accept", "*/*");
        if (hk != null) c.setRequestProperty(hk, hv);
        if (body != null) {
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            try (OutputStream o = c.getOutputStream()) { o.write(body.getBytes(StandardCharsets.UTF_8)); }
        }
        Resp r = new Resp();
        r.code = c.getResponseCode();
        InputStream in = r.code < 400 ? c.getInputStream() : c.getErrorStream();
        r.body = in == null ? new byte[0] : readAll(in);
        c.disconnect();
        return r;
    }

    private static Resp httpBytes(String url, byte[] data, String hk, String hv) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(30000);
        c.setReadTimeout(300000);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setFixedLengthStreamingMode(data.length);
        c.setRequestProperty("Content-Type", "application/octet-stream");
        if (hk != null) c.setRequestProperty(hk, hv);
        try (OutputStream o = c.getOutputStream()) { o.write(data); }
        Resp r = new Resp();
        r.code = c.getResponseCode();
        InputStream in = r.code < 400 ? c.getInputStream() : c.getErrorStream();
        r.body = in == null ? new byte[0] : readAll(in);
        c.disconnect();
        return r;
    }

    private String serverBase() {
        String base = prefs.getString("key_raagamurl", "").trim();
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        if (!base.isEmpty() && !base.startsWith("http")) base = "https://" + base;
        return base;
    }

    private String serverAuth() {
        String key = prefs.getString("key_raagam", "").trim();
        return key.isEmpty() ? null : "Bearer " + key;
    }

    private void voiceEvent(String kind, JSONObject data) { callback("onVoice", kind, data); }

    private File voiceBackup(String name) {
        File d = new File(getFilesDir(), "voices");
        if (!d.exists()) d.mkdirs();
        return new File(d, name.replaceAll("[^a-zA-Z0-9_-]", "") + ".zip");
    }

    /** Send a song file from the phone to our server; returns its path there. */
    private String uploadToServer(String localPath) throws Exception {
        File f = new File(localPath);
        if (!f.exists()) throw new Exception("song file missing");
        String name = f.getName();
        String ext = name.contains(".") ? name.substring(name.lastIndexOf('.') + 1) : "mp3";
        HttpURLConnection c = (HttpURLConnection) new URL(serverBase() + "/upload?ext=" + Uri.encode(ext)).openConnection();
        c.setConnectTimeout(30000);
        c.setReadTimeout(300000);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setFixedLengthStreamingMode(f.length());
        c.setRequestProperty("Content-Type", "application/octet-stream");
        String auth = serverAuth();
        if (auth != null) c.setRequestProperty("Authorization", auth);
        try (InputStream in = new FileInputStream(f); OutputStream o = c.getOutputStream()) { copy(in, o); }
        Resp r = new Resp();
        r.code = c.getResponseCode();
        InputStream in = r.code < 400 ? c.getInputStream() : c.getErrorStream();
        r.body = in == null ? new byte[0] : readAll(in);
        c.disconnect();
        if (r.code != 200) throw new Exception("Upload: " + errText(r));
        return new JSONObject(r.text()).getString("path");
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != PICK_VOICE) return;
        final String name = pendingVoiceName;
        pendingVoiceName = null;
        if (res != RESULT_OK || data == null || name == null) {
            try { voiceEvent("upload", new JSONObject().put("cancel", true)); } catch (Exception ignored) { }
            return;
        }
        final java.util.ArrayList<Uri> uris = new java.util.ArrayList<>();
        if (data.getClipData() != null) {
            for (int i = 0; i < data.getClipData().getItemCount(); i++) uris.add(data.getClipData().getItemAt(i).getUri());
        } else if (data.getData() != null) uris.add(data.getData());
        voiceWorker.execute(() -> {
            int done = 0, files = 0;
            String err = null;
            for (Uri u : uris) {
                try {
                    byte[] bytes;
                    try (InputStream in = getContentResolver().openInputStream(u)) { bytes = readAll(in); }
                    String type = getContentResolver().getType(u);
                    String ext = type != null && type.contains("/") ? type.substring(type.indexOf('/') + 1) : "mp3";
                    if (ext.equals("mpeg")) ext = "mp3";
                    String url = serverBase() + "/voice/upload?name=" + Uri.encode(name) + "&ext=" + Uri.encode(ext);
                    String auth = serverAuth();
                    Resp r = httpBytes(url, bytes, auth == null ? null : "Authorization", auth);
                    if (r.code != 200) { err = errText(r); continue; }
                    files = new JSONObject(r.text()).optInt("files", files);
                    done++;
                } catch (Exception e) { err = String.valueOf(e.getMessage()); }
            }
            try {
                JSONObject o = new JSONObject().put("done", done).put("total", uris.size()).put("files", files);
                if (err != null) o.put("error", err);
                voiceEvent("upload", o);
            } catch (Exception ignored) { }
        });
    }

    private static String errText(Resp r) {
        String t = r.text();
        if (t.trim().startsWith("<")) {
            // An HTML page means we reached a website, not Raagam Server (wrong link or server off).
            return "HTTP " + r.code + ": Server link తప్పు / సర్వర్ ఆఫ్‌లో ఉంది (Server link wrong or server off)";
        }
        try {
            JSONObject j = new JSONObject(t);
            Object d = j.opt("detail");
            if (d instanceof JSONObject) return ((JSONObject) d).optString("message", d.toString());
            if (d != null) return d.toString();
            if (j.has("message")) return j.optString("message");
        } catch (Exception ignored) { }
        return "HTTP " + r.code + (t.isEmpty() ? "" : ": " + t.substring(0, Math.min(200, t.length())));
    }

    private static String first(JSONArray a) {
        if (a == null || a.length() == 0) return null;
        String s = a.optString(0, null);
        return (s == null || s.isEmpty()) ? null : s;
    }

    private void progress(String id, String step) {
        try { callback("onProg", id, new JSONObject().put("step", step)); } catch (Exception ignored) { }
    }

    private byte[] elevenLabs(String body) throws Exception {
        String key = prefs.getString("key_eleven", "");
        if (key.isEmpty()) throw new Exception("NO_KEY");
        Resp r = http("POST", ELEVEN_URL, body, "xi-api-key", key);
        if (r.code != 200) throw new Exception(errText(r));
        if (r.body.length < 10000) throw new Exception(errText(r));
        return r.body;
    }

    private byte[] modelsLab(String id, String bodyJson) throws Exception {
        String key = prefs.getString("key_modelslab", "");
        if (key.isEmpty()) throw new Exception("NO_KEY");
        JSONObject b = new JSONObject(bodyJson);
        b.put("key", key);
        Resp r = http("POST", MODELSLAB_URL, b.toString(), null, null);
        JSONObject j;
        try { j = new JSONObject(r.text()); } catch (Exception e) { throw new Exception(errText(r)); }
        String fetchUrl = j.optString("fetch_result", "");
        long deadline = System.currentTimeMillis() + 9 * 60 * 1000L;

        while (true) {
            String st = j.optString("status", "");
            if (st.equals("error") || st.equals("failed")) throw new Exception(j.optString("message", j.toString()));
            String link = first(j.optJSONArray("output"));
            if (link == null) link = first(j.optJSONArray("future_links"));
            if (link == null) link = first(j.optJSONArray("links"));

            if (link != null) {
                Resp a = http("GET", link, null, null, null);
                if (a.code == 200 && a.body.length > 20000) return a.body;
            } else if (st.equals("success")) {
                throw new Exception("No audio link in result");
            }

            if (System.currentTimeMillis() > deadline) throw new Exception("TIMEOUT");
            progress(id, "wait");
            int eta = Math.max(8, Math.min(30, j.optInt("eta", 15)));
            Thread.sleep(eta * 1000L);

            if (!fetchUrl.isEmpty()) {
                JSONObject fb = new JSONObject().put("key", key);
                Resp f = http("POST", fetchUrl, fb.toString(), null, null);
                try {
                    JSONObject nj = new JSONObject(f.text());
                    if (!nj.has("future_links") && j.has("future_links")) nj.put("future_links", j.get("future_links"));
                    j = nj;
                } catch (Exception ignored) { /* keep old j and retry */ }
            }
        }
    }

    /**
     * Our own server: ACE-Step 1.5 (open source, MIT) running on a free Kaggle GPU,
     * reached through the URL the Raagam Server notebook prints.
     */
    private byte[] ownServer(String id, String bodyJson) throws Exception {
        String base = prefs.getString("key_raagamurl", "").trim();
        String key = prefs.getString("key_raagam", "").trim();
        if (base.isEmpty()) throw new Exception("NO_KEY");
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        if (!base.startsWith("http")) base = "https://" + base;
        String auth = key.isEmpty() ? null : "Bearer " + key;

        JSONObject req = new JSONObject(bodyJson);
        String voice = req.optString("_voice", "");
        int pitch = req.optInt("_pitch", 0);
        req.remove("_voice");
        req.remove("_pitch");
        String srcLocal = req.optString("_src_local", "");
        req.remove("_src_local");
        if (!srcLocal.isEmpty()) {
            progress(id, "upload");
            req.put("src_audio_path", uploadToServer(srcLocal));
        }
        bodyJson = req.toString();

        Resp r = http("POST", base + "/release_task", bodyJson, auth == null ? null : "Authorization", auth);
        if (r.code != 200) throw new Exception(r.code == 401 ? "Server key తప్పు / server key wrong" : errText(r));
        JSONObject j = new JSONObject(r.text());
        JSONObject data = j.optJSONObject("data");
        String task = data != null ? data.optString("task_id", "") : j.optString("task_id", "");
        if (task.isEmpty()) throw new Exception(j.optString("error", "No task id"));

        long deadline = System.currentTimeMillis() + 20 * 60 * 1000L;
        while (System.currentTimeMillis() < deadline) {
            Thread.sleep(5000);
            JSONObject q = new JSONObject().put("task_id_list", new JSONArray().put(task));
            Resp qr = http("POST", base + "/query_result", q.toString(), auth == null ? null : "Authorization", auth);
            if (qr.code != 200) continue;
            JSONObject qj;
            try { qj = new JSONObject(qr.text()); } catch (Exception e) { continue; }
            JSONArray arr = qj.optJSONArray("data");
            if (arr == null || arr.length() == 0) continue;
            JSONObject item = arr.optJSONObject(0);
            if (item == null) continue;
            int st = item.optInt("status", 0);
            if (st == 0) { progress(id, "wait"); continue; }

            Object res = item.opt("result");
            if (res instanceof String) {
                try { res = new org.json.JSONTokener((String) res).nextValue(); } catch (Exception ignored) { }
            }
            JSONObject first = null;
            if (res instanceof JSONArray) first = ((JSONArray) res).optJSONObject(0);
            else if (res instanceof JSONObject) first = (JSONObject) res;

            if (st == 2) {
                String msg = first != null ? first.optString("error", first.optString("message", "")) : "";
                throw new Exception(msg.isEmpty() ? "Server lo paata fail ayyindi" : msg);
            }
            String file = first != null ? first.optString("file", "") : "";
            if (file.isEmpty()) throw new Exception("No audio file in result");
            if (!voice.isEmpty()) {
                progress(id, "voice");
                file = singInVoice(base, auth, voice, file, pitch, id);
            }
            String url = file.startsWith("http") ? file : base + (file.startsWith("/") ? "" : "/") + file;
            Resp a = http("GET", url, null, auth == null ? null : "Authorization", auth);
            if (a.code != 200 || a.body.length < 10000) throw new Exception("Audio download: " + errText(a));
            return a.body;
        }
        throw new Exception("TIMEOUT");
    }

    /** Ask our gateway to re-sing the finished song in the user's own trained voice. */
    private String singInVoice(String base, String auth, String voice, String file, int pitch, String id) throws Exception {
        String hk = auth == null ? null : "Authorization";
        JSONObject b = new JSONObject().put("name", voice).put("file", file).put("pitch", pitch);
        Resp r = http("POST", base + "/voice/sing", b.toString(), hk, auth);
        if (r.code != 200) throw new Exception("Naa gonthu: " + errText(r));
        String job = new JSONObject(r.text()).optString("id", "");
        long deadline = System.currentTimeMillis() + 20 * 60 * 1000L;
        while (System.currentTimeMillis() < deadline) {
            Thread.sleep(5000);
            Resp q = http("GET", base + "/voice/job?id=" + Uri.encode(job), null, hk, auth);
            if (q.code != 200) continue;
            JSONObject j = new JSONObject(q.text());
            String st = j.optString("state", "");
            if (st.equals("done")) return j.optString("file", "");
            if (st.equals("error")) throw new Exception("Naa gonthu: " + j.optString("error", "failed"));
        }
        throw new Exception("TIMEOUT");
    }

    // ---------- bridge for the page ----------

    private class Bridge {

        @JavascriptInterface
        public String getKey(String provider) { return prefs.getString("key_" + provider, ""); }

        @JavascriptInterface
        public void setKey(String provider, String value) {
            prefs.edit().putString("key_" + provider, value == null ? "" : value.trim()).apply();
        }

        @JavascriptInterface
        public void generate(String id, String provider, String bodyJson) {
            worker.execute(() -> {
                try {
                    progress(id, "start");
                    byte[] audio = "raagam".equals(provider) ? ownServer(id, bodyJson)
                            : "eleven".equals(provider) ? elevenLabs(bodyJson) : modelsLab(id, bodyJson);
                    File out = new File(songDir(), id + ".mp3");
                    try (FileOutputStream o = new FileOutputStream(out)) { o.write(audio); }
                    callback("onGen", id, new JSONObject().put("path", out.getAbsolutePath()));
                } catch (Throwable e) {
                    try { callback("onGen", id, new JSONObject().put("error", String.valueOf(e.getMessage()))); } catch (Exception ignored) { }
                }
            });
        }

        /** Generic call to our server; answer arrives in window.onApi(reqId, json). */
        @JavascriptInterface
        public void api(String reqId, String method, String path, String body) {
            voiceWorker.execute(() -> {
                JSONObject out = new JSONObject();
                try {
                    String auth = serverAuth();
                    String base = serverBase();
                    if (base.isEmpty()) throw new Exception("NO_SERVER");
                    Resp r = http(method, base + path, "POST".equals(method) ? (body == null || body.isEmpty() ? "{}" : body) : null,
                            auth == null ? null : "Authorization", auth);
                    out.put("code", r.code);
                    if (r.code == 200) out.put("data", new org.json.JSONTokener(r.text()).nextValue());
                    else out.put("error", errText(r));
                } catch (Exception e) {
                    try { out.put("code", 0).put("error", String.valueOf(e.getMessage())); } catch (Exception ignored) { }
                }
                callback("onApi", reqId, out);
            });
        }

        /** Split a song into vocals + music; answer in window.onStems(id, json). */
        @JavascriptInterface
        public void stems(String id, String localPath) {
            worker.execute(() -> {
                JSONObject out = new JSONObject();
                try {
                    String base = serverBase();
                    String auth = serverAuth();
                    String hk = auth == null ? null : "Authorization";
                    String path = uploadToServer(localPath);
                    Resp r = http("POST", base + "/stems", new JSONObject().put("path", path).toString(), hk, auth);
                    if (r.code != 200) throw new Exception(errText(r));
                    String job = new JSONObject(r.text()).getString("id");
                    long deadline = System.currentTimeMillis() + 15 * 60 * 1000L;
                    JSONObject files = null;
                    while (System.currentTimeMillis() < deadline) {
                        Thread.sleep(4000);
                        Resp q = http("GET", base + "/job?id=" + Uri.encode(job), null, hk, auth);
                        if (q.code != 200) continue;
                        JSONObject j = new JSONObject(q.text());
                        if ("error".equals(j.optString("state"))) throw new Exception(j.optString("error", "stems failed"));
                        if ("done".equals(j.optString("state"))) { files = j.getJSONObject("files"); break; }
                    }
                    if (files == null) throw new Exception("TIMEOUT");
                    for (String k : new String[]{"vocals", "instrumental"}) {
                        Resp a = http("GET", base + files.getString(k), null, hk, auth);
                        if (a.code != 200) throw new Exception("download " + k);
                        File f = new File(songDir(), id + "_" + k + ".mp3");
                        try (FileOutputStream o = new FileOutputStream(f)) { o.write(a.body); }
                        out.put(k, f.getAbsolutePath());
                    }
                } catch (Exception e) {
                    try { out.put("error", String.valueOf(e.getMessage())); } catch (Exception ignored) { }
                }
                callback("onStems", id, out);
            });
        }

        @JavascriptInterface
        public boolean hasBackup(String name) { return voiceBackup(name).length() > 1000; }

        @JavascriptInterface
        public void deleteBackup(String name) { voiceBackup(name).delete(); }

        /** Download a trained voice from the server and keep it on the phone. */
        @JavascriptInterface
        public void backupVoice(String name) {
            voiceWorker.execute(() -> {
                boolean ok = false;
                try {
                    HttpURLConnection c = (HttpURLConnection) new URL(serverBase() + "/voice/export?name=" + Uri.encode(name)).openConnection();
                    c.setConnectTimeout(30000);
                    c.setReadTimeout(600000);
                    String auth = serverAuth();
                    if (auth != null) c.setRequestProperty("Authorization", auth);
                    if (c.getResponseCode() == 200) {
                        File tmp = new File(voiceBackup(name).getPath() + ".part");
                        try (InputStream in = c.getInputStream(); OutputStream o = new FileOutputStream(tmp)) { copy(in, o); }
                        ok = tmp.length() > 1000 && tmp.renameTo(voiceBackup(name));
                    }
                    c.disconnect();
                } catch (Exception ignored) { }
                try { voiceEvent("backup", new JSONObject().put("name", name).put("ok", ok)); } catch (Exception ignored) { }
            });
        }

        /** Send a phone backup to a fresh server so the voice works again without training. */
        @JavascriptInterface
        public void restoreVoice(String name) {
            voiceWorker.execute(() -> {
                boolean ok = false;
                try {
                    File f = voiceBackup(name);
                    if (f.length() > 1000) {
                        HttpURLConnection c = (HttpURLConnection) new URL(serverBase() + "/voice/import?name=" + Uri.encode(name)).openConnection();
                        c.setConnectTimeout(30000);
                        c.setReadTimeout(600000);
                        c.setRequestMethod("POST");
                        c.setDoOutput(true);
                        c.setFixedLengthStreamingMode(f.length());
                        c.setRequestProperty("Content-Type", "application/zip");
                        String auth = serverAuth();
                        if (auth != null) c.setRequestProperty("Authorization", auth);
                        try (InputStream in = new FileInputStream(f); OutputStream o = c.getOutputStream()) { copy(in, o); }
                        ok = c.getResponseCode() == 200;
                        c.disconnect();
                    }
                } catch (Exception ignored) { }
                try { voiceEvent("restore", new JSONObject().put("name", name).put("ok", ok)); } catch (Exception ignored) { }
            });
        }

        @JavascriptInterface
        public void pickVoice(String name) {
            main.post(() -> {
                pendingVoiceName = name;
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("audio/*");
                i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                try { startActivityForResult(i, PICK_VOICE); }
                catch (Exception e) { pendingVoiceName = null; }
            });
        }

        @JavascriptInterface
        public void trainVoice(String name, int epochs) {
            voiceWorker.execute(() -> {
                try {
                    String auth = serverAuth();
                    JSONObject b = new JSONObject().put("name", name).put("epochs", epochs);
                    Resp r = http("POST", serverBase() + "/voice/train", b.toString(), auth == null ? null : "Authorization", auth);
                    JSONObject o = r.code == 200 ? new JSONObject(r.text()) : new JSONObject().put("error", errText(r));
                    voiceEvent("train", o);
                } catch (Exception e) {
                    try { voiceEvent("train", new JSONObject().put("error", String.valueOf(e.getMessage()))); } catch (Exception ignored) { }
                }
            });
        }

        @JavascriptInterface
        public void voiceStatus(String name) {
            voiceWorker.execute(() -> {
                try {
                    String auth = serverAuth();
                    Resp r = http("GET", serverBase() + "/voice/status?name=" + Uri.encode(name), null, auth == null ? null : "Authorization", auth);
                    JSONObject o = r.code == 200 ? new JSONObject(r.text()) : new JSONObject().put("error", errText(r));
                    voiceEvent("status", o);
                } catch (Exception e) {
                    try { voiceEvent("status", new JSONObject().put("error", String.valueOf(e.getMessage()))); } catch (Exception ignored) { }
                }
            });
        }

        @JavascriptInterface
        public void play(String path) {
            main.post(() -> {
                try {
                    if (mp != null) mp.release();
                    mp = new MediaPlayer();
                    mp.setDataSource(path);
                    mp.setOnCompletionListener(m -> js("window.onEnd&&window.onEnd()"));
                    mp.prepare();
                    mp.start();
                } catch (Exception e) {
                    mp = null;
                    js("window.onPlayErr&&window.onPlayErr()");
                }
            });
        }

        @JavascriptInterface
        public void pause() { main.post(() -> { if (mp != null && mp.isPlaying()) mp.pause(); }); }

        @JavascriptInterface
        public void resume() { main.post(() -> { if (mp != null) mp.start(); }); }

        @JavascriptInterface
        public void stop() { main.post(() -> { if (mp != null) { mp.release(); mp = null; } }); }

        @JavascriptInterface
        public void seek(int ms) { main.post(() -> { if (mp != null) mp.seekTo(ms); }); }

        @JavascriptInterface
        public String pos() {
            try {
                MediaPlayer m = mp;
                if (m == null) return "0,0,0";
                return m.getCurrentPosition() + "," + m.getDuration() + "," + (m.isPlaying() ? 1 : 0);
            } catch (Exception e) { return "0,0,0"; }
        }

        @JavascriptInterface
        public boolean exists(String path) { return path != null && new File(path).exists(); }

        @JavascriptInterface
        public void remove(String path) { if (path != null) new File(path).delete(); }

        @JavascriptInterface
        public String saveToPhone(String path, String title) {
            if (Build.VERSION.SDK_INT < 29) return "old";
            try {
                String name = title.replaceAll("[\\\\/:*?\"<>|]", "").trim();
                if (name.isEmpty()) name = "Raagam";
                ContentValues v = new ContentValues();
                v.put(MediaStore.Audio.Media.DISPLAY_NAME, name + ".mp3");
                v.put(MediaStore.Audio.Media.MIME_TYPE, "audio/mpeg");
                v.put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/Raagam");
                v.put(MediaStore.Audio.Media.TITLE, name);
                Uri uri = getContentResolver().insert(MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v);
                if (uri == null) return "fail";
                try (OutputStream o = getContentResolver().openOutputStream(uri);
                     InputStream in = new FileInputStream(path)) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
                }
                return "ok";
            } catch (Exception e) {
                return "fail";
            }
        }

        @JavascriptInterface
        public void openUrl(String url) {
            main.post(() -> {
                try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); } catch (Exception ignored) { }
            });
        }
    }
}
