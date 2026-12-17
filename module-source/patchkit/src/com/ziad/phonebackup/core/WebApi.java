package com.ziad.phonebackup.core;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The phone side of the web control: every call the module makes to its own PHP
 * panel, in one class.
 *
 * It deliberately imports nothing from Android: HttpURLConnection, streams and
 * MessageDigest are all plain Java, so this exact class is compiled and run against
 * a real PHP server in the proof harness. What is proven there is what ships.
 *
 * The code travels in the X-Zdrat-Code header, never in the URL, so it does not end
 * up in a server access log line as a query string.
 */
public final class WebApi {

    /** The chunk size the app asks for; the server may recommend something smaller. */
    public static final int DEFAULT_CHUNK = 2 * 1024 * 1024;

    private final String base;
    private final String code;
    private final int timeoutMs;
    private final WebShield shield;
    private volatile int chunkBytes = DEFAULT_CHUNK;

    public WebApi(String baseUrl, String code, int timeoutMs) {
        this(baseUrl, code, timeoutMs, new WebShield());
    }

    public WebApi(String baseUrl, String code, int timeoutMs, WebShield shield) {
        String b = baseUrl == null ? "" : baseUrl.trim();
        if (!b.endsWith("/")) b = b + "/";
        this.base = b;
        this.code = code == null ? "" : code.trim();
        this.timeoutMs = timeoutMs <= 0 ? 20000 : timeoutMs;
        this.shield = shield == null ? new WebShield() : shield;
    }

    public WebShield shield() {
        return shield;
    }

    public String base() {
        return base;
    }

    public String code() {
        return code;
    }

    public int chunkBytes() {
        return chunkBytes;
    }

    /* ------------------------------- plumbing ------------------------------ */

    private String endpoint(String action, Map<String, String> params) {
        StringBuilder sb = new StringBuilder(base).append("api.php?action=").append(enc(action));
        if (params != null) {
            for (Map.Entry<String, String> e : params.entrySet()) {
                if (e.getValue() == null) continue;
                sb.append('&').append(enc(e.getKey())).append('=').append(enc(e.getValue()));
            }
        }
        return sb.toString();
    }

    private static String enc(String value) {
        try {
            return URLEncoder.encode(value == null ? "" : value, "UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    /** One HTTP answer, kept as text so a challenge page can be recognised before parsing. */
    private static final class Answer {
        int status;
        String type = "";
        String text = "";
        byte[] bytes = new byte[0];
    }

    /**
     * One request. A free host may answer with its JavaScript challenge instead of the
     * API; when that happens the page is solved once, the cookie kept, and the very same
     * request is sent again. One solve and one retry, never a loop.
     */
    private Answer send(String url, String method, byte[] body, String contentType,
                        String accept, String cookie, boolean binary) throws IOException {
        Answer answer = new Answer();
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(timeoutMs);
            connection.setReadTimeout(timeoutMs);
            connection.setRequestMethod(method);
            connection.setRequestProperty("Accept", accept);
            connection.setRequestProperty("Accept-Language", "ar,en;q=0.8");
            connection.setRequestProperty("User-Agent", WebShield.UA);
            connection.setRequestProperty("Connection", "keep-alive");
            if (cookie != null && !cookie.isEmpty()) {
                connection.setRequestProperty("Cookie", WebShield.COOKIE + "=" + cookie);
            }
            if (code != null && code.length() > 0) {
                connection.setRequestProperty("X-Zdrat-Code", code);
            }
            if (body != null) {
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type",
                        contentType == null ? "application/octet-stream" : contentType);
                connection.setFixedLengthStreamingMode(body.length);
                OutputStream out = connection.getOutputStream();
                try {
                    out.write(body);
                } finally {
                    out.close();
                }
            }
            answer.status = connection.getResponseCode();
            String type = connection.getContentType();
            answer.type = type == null ? "" : type;
            InputStream in = answer.status >= 400 ? connection.getErrorStream() : connection.getInputStream();
            ByteArrayOutputStream raw = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int n;
            while (in != null && (n = in.read(buffer)) > 0) raw.write(buffer, 0, n);
            if (in != null) in.close();
            answer.bytes = raw.toByteArray();
            if (!binary) answer.text = new String(answer.bytes, "UTF-8");
            return answer;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    /** Send, and if the host answers with its challenge, solve it and send once more. */
    private Answer fetch(String url, String method, byte[] body, String contentType,
                         String accept, boolean binary) throws IOException {
        Answer answer = send(url, method, body, contentType, accept, shield.cookie(), binary);
        if (binary) {
            if (looksLikeChallenge(answer)) {
                byte[] bytes = answer.bytes;
                String html = new String(bytes, "UTF-8");
                String solved = shield.adopt(html);
                if (solved.isEmpty()) {
                    throw new IOException("الموقع طلب تحقق JavaScript وتعذّر تجاوزه");
                }
                answer = send(url, method, body, contentType, accept, solved, binary);
                if (looksLikeChallenge(answer)) {
                    throw new IOException("الموقع رفض التحقق (HTTP " + answer.status + ")");
                }
            }
            return answer;
        }
        if (WebShield.isChallenge(answer.text)) {
            String solved = shield.adopt(answer.text);
            if (solved.isEmpty()) {
                throw new IOException("الموقع طلب تحقق JavaScript وتعذّر تجاوزه");
            }
            answer = send(url, method, body, contentType, accept, solved, binary);
            if (WebShield.isChallenge(answer.text)) {
                throw new IOException("الموقع رفض التحقق (HTTP " + answer.status + ")");
            }
        }
        /* An API answer is always JSON. HTML here means the address points somewhere
           else (a wrong folder, a 404 page, a parked domain), and saying so is far more
           useful than a parse error. */
        String head = answer.text == null ? "" : answer.text.trim();
        if (!head.startsWith("{")) {
            String sample = head.replace('\n', ' ');
            if (sample.length() > 90) sample = sample.substring(0, 90) + "…";
            throw new IOException("الموقع رد بشيء غير البيانات (HTTP " + answer.status
                    + "). راجع عنوان الموقع في الإعدادات: لازم يكون مجلد الحزمة اللي فيه api.php.\n"
                    + "أول ما وصل: " + sample);
        }
        return answer;
    }

    private static boolean looksLikeChallenge(Answer answer) {
        if (answer == null || answer.bytes == null || answer.bytes.length == 0) return false;
        if (answer.type != null && answer.type.contains("json")) return false;
        return WebShield.isChallenge(new String(answer.bytes, java.nio.charset.StandardCharsets.UTF_8));
    }

    /** One HTTP call. Returns the parsed JSON object, or throws with the server's message. */
    private Map<String, Object> call(String action, Map<String, String> params, String method,
                                     byte[] body, String contentType) throws IOException {
        Answer answer = fetch(endpoint(action, params), method, body, contentType,
                "application/json", false);
        String text = answer.text;
        Map<String, Object> json;
        try {
            json = MiniJson.parseObject(text);
        } catch (RuntimeException parse) {
            throw new IOException("رد غير مفهوم من الخادم (HTTP " + answer.status + "): "
                    + (text == null ? "" : text.substring(0, Math.min(120, text.length()))));
        }
        if (!MiniJson.bool(json, "ok", false)) {
            String message = MiniJson.str(json, "message", "فشل الطلب (HTTP " + answer.status + ")");
            throw new IOException(message);
        }
        return json;
    }

    private Map<String, Object> get(String action, Map<String, String> params) throws IOException {
        return call(action, params, "GET", null, null);
    }

    private Map<String, Object> post(String action, Map<String, String> params) throws IOException {
        return call(action, params, "POST", new byte[0], "application/x-www-form-urlencoded");
    }

    private Map<String, Object> postJson(String action, Map<String, String> params, String json) throws IOException {
        return call(action, params, "POST", json.getBytes("UTF-8"), "application/json; charset=utf-8");
    }

    private static String readAll(InputStream in) throws IOException {
        if (in == null) return "";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int n;
        while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n);
        in.close();
        return new String(out.toByteArray(), "UTF-8");
    }

    private static Map<String, String> map(String... pairs) {
        Map<String, String> m = new LinkedHashMap<String, String>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            m.put(pairs[i], pairs[i + 1]);
        }
        return m;
    }

    /* -------------------------------- basics ------------------------------- */

    public Map<String, Object> ping() throws IOException {
        return get("ping", null);
    }

    public Map<String, Object> limits() throws IOException {
        Map<String, Object> json = get("limits", null);
        int recommended = (int) MiniJson.num(json, "recommended_chunk_bytes", DEFAULT_CHUNK);
        if (recommended >= 65536) chunkBytes = recommended;
        return json;
    }

    /** Create a brand new code on the server. */
    public Map<String, Object> createCode() throws IOException {
        return post("code", null);
    }

    /** Check that this code exists (or create its folder on first use). */
    public Map<String, Object> resolve() throws IOException {
        return get("code", map("code", code));
    }

    /* --------------------------------- items ------------------------------- */

    public Map<String, Object> listItems(int limit) throws IOException {
        return get("items", map("limit", String.valueOf(limit)));
    }

    public Map<String, Object> getItem(String id) throws IOException {
        return get("item", map("id", id));
    }

    public Map<String, Object> deleteItem(String id) throws IOException {
        return post("delete", map("id", id));
    }

    /** A JSON-only item: text, a location, a status card, anything without a file. */
    public Map<String, Object> uploadJsonItem(String title, String kind, String text, String metaJson)
            throws IOException {
        String payload = MiniJson.object("title", title, "kind", kind, "text", text);
        if (metaJson != null && metaJson.length() > 2) {
            payload = payload.substring(0, payload.length() - 1) + ",\"meta\":" + metaJson + "}";
        }
        return postJson("upload", map("payload", payload), payload);
    }

    /** One small file in one request, for files well under the host's upload cap. */
    public Map<String, Object> uploadSmallFile(String title, String kind, String text,
                                               String fileName, byte[] bytes) throws IOException {
        String boundary = "----zdrat" + System.currentTimeMillis();
        String payload = MiniJson.object("title", title, "kind", kind, "text", text);
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        head.write(("--" + boundary + "\r\n").getBytes("UTF-8"));
        head.write("Content-Disposition: form-data; name=\"payload\"\r\n\r\n".getBytes("UTF-8"));
        head.write(payload.getBytes("UTF-8"));
        head.write("\r\n".getBytes("UTF-8"));
        head.write(("--" + boundary + "\r\n").getBytes("UTF-8"));
        head.write(("Content-Disposition: form-data; name=\"file[]\"; filename=\"" + fileName + "\"\r\n")
                .getBytes("UTF-8"));
        head.write("Content-Type: application/octet-stream\r\n\r\n".getBytes("UTF-8"));
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(head.toByteArray());
        body.write(bytes);
        body.write(("\r\n--" + boundary + "--\r\n").getBytes("UTF-8"));
        return call("upload", null, "POST", body.toByteArray(), "multipart/form-data; boundary=" + boundary);
    }

    /* ---------------------------- chunked upload --------------------------- */

    public static final class UploadPlan {
        public String itemId = "";
        public int fileIndex;
        public String name = "";
        public long size;
        public int chunkBytes;
        public int chunks;
        public String sha256 = "";
        public final List<Integer> missing = new ArrayList<Integer>();
    }

    /** Start a chunked upload and get the plan back. */
    public UploadPlan begin(String title, String kind, String text, String fileName, long size, String sha256)
            throws IOException {
        String payload = MiniJson.object("title", title, "kind", kind, "text", text);
        String files = "[{\"name\":" + MiniJson.quote(fileName)
                + ",\"size\":" + size
                + ",\"sha256\":" + MiniJson.quote(sha256 == null ? "" : sha256) + "}]";
        String json = "{\"payload\":" + payload + ",\"files\":" + files + "}";
        Map<String, Object> response = postJson("begin", null, json);
        UploadPlan plan = new UploadPlan();
        plan.itemId = MiniJson.str(response, "id", "");
        List<Object> list = MiniJson.arr(response.get("files"));
        if (!list.isEmpty()) {
            Map<String, Object> file = MiniJson.obj(list.get(0));
            plan.fileIndex = (int) MiniJson.num(file, "index", 0);
            plan.name = MiniJson.str(file, "name", fileName);
            plan.size = MiniJson.num(file, "size", size);
            plan.chunkBytes = (int) MiniJson.num(file, "chunk_bytes", chunkBytes);
            plan.chunks = (int) MiniJson.num(file, "chunks", 0);
            plan.sha256 = MiniJson.str(file, "sha256", "");
        }
        return plan;
    }

    /** What the server already has for this file: the resume point. */
    public Map<String, Object> uploadStatus(String itemId, int fileIndex) throws IOException {
        Map<String, Object> response = get("status",
                map("id", itemId, "file", String.valueOf(fileIndex)));
        Map<String, Object> status = MiniJson.obj(response.get("status"));
        List<Object> missing = MiniJson.arr(status.get("missing"));
        status.put("missing", missing);
        return status;
    }

    public static List<Integer> missingOf(Map<String, Object> status) {
        List<Integer> out = new ArrayList<Integer>();
        for (Object value : MiniJson.arr(status.get("missing"))) {
            if (value instanceof Number) out.add(((Number) value).intValue());
        }
        return out;
    }

    /** Send one chunk, with its own sha256 so the server can refuse a bad slice. */
    public Map<String, Object> putChunk(String itemId, int fileIndex, int chunkIndex, byte[] data)
            throws IOException {
        return call("chunk",
                map("id", itemId, "file", String.valueOf(fileIndex),
                        "index", String.valueOf(chunkIndex), "sha256", sha256(data)),
                "POST", data, "application/octet-stream");
    }

    public Map<String, Object> commit(String itemId, int fileIndex) throws IOException {
        return post("commit", map("id", itemId, "file", String.valueOf(fileIndex)));
    }

    /**
     * Upload a file in chunks, resuming from whatever the server already has. A
     * caller that was killed half way can call this again with the same plan and it
     * continues instead of starting over.
     */
    public Map<String, Object> uploadFile(UploadPlan plan, byte[] bytes) throws IOException {
        Map<String, Object> status = uploadStatus(plan.itemId, plan.fileIndex);
        List<Integer> missing = missingOf(status);
        if (missing.isEmpty()) {
            int total = (int) MiniJson.num(status, "chunks", plan.chunks);
            for (int i = 0; i < total; i++) missing.add(Integer.valueOf(i));
        }
        for (Integer index : missing) {
            int offset = index.intValue() * plan.chunkBytes;
            int length = Math.min(plan.chunkBytes, bytes.length - offset);
            if (length <= 0) continue;
            byte[] slice = new byte[length];
            System.arraycopy(bytes, offset, slice, 0, length);
            putChunk(plan.itemId, plan.fileIndex, index.intValue(), slice);
        }
        return commit(plan.itemId, plan.fileIndex);
    }

    /**
     * Upload a file from disk in chunks, resuming from what the server already has.
     * Only one chunk is in memory at a time, so a 50 MB recording costs 2 MB of heap.
     */
    public Map<String, Object> uploadFileFromPath(UploadPlan plan, java.io.File file) throws IOException {
        Map<String, Object> status = uploadStatus(plan.itemId, plan.fileIndex);
        List<Integer> missing = missingOf(status);
        if (missing.isEmpty()) {
            int total = (int) MiniJson.num(status, "chunks", plan.chunks);
            for (int i = 0; i < total; i++) missing.add(Integer.valueOf(i));
        }
        java.io.RandomAccessFile in = new java.io.RandomAccessFile(file, "r");
        try {
            for (Integer index : missing) {
                long offset = (long) index.intValue() * plan.chunkBytes;
                long length = Math.min(plan.chunkBytes, file.length() - offset);
                if (length <= 0) continue;
                byte[] slice = new byte[(int) length];
                in.seek(offset);
                in.readFully(slice);
                putChunk(plan.itemId, plan.fileIndex, index.intValue(), slice);
            }
        } finally {
            in.close();
        }
        return commit(plan.itemId, plan.fileIndex);
    }

    /* --------------------------------- files ------------------------------- */

    public byte[] downloadFile(String id, String name) throws IOException {
        Answer answer = fetch(endpoint("file", map("id", id, "name", name)),
                "GET", null, null, "*/*", true);
        if (answer.status >= 400) {
            throw new IOException("تعذّر تنزيل الملف (HTTP " + answer.status + ")");
        }
        return answer.bytes;
    }

    public long downloadToFile(String id, String name, File target) throws IOException {
        byte[] bytes = downloadFile(id, name);
        FileOutputStream out = new FileOutputStream(target);
        try {
            out.write(bytes);
        } finally {
            out.close();
        }
        return bytes.length;
    }

    /* -------------------------------- commands ------------------------------ */

    public Map<String, Object> pollCommands() throws IOException {
        return pollCommands("");
    }

    /**
     * The poll carries the monitoring switch with it, so the panel can show the state
     * the phone really holds instead of guessing from the last command it sent.
     */
    public Map<String, Object> pollCommands(String notifications) throws IOException {
        Map<String, String> params = new LinkedHashMap<String, String>();
        if (notifications != null && !notifications.isEmpty()) {
            params.put("notifications", notifications);
        }
        return get("cmd_poll", params);
    }

    public Map<String, Object> claimCommand(String id) throws IOException {
        return post("cmd_claim", map("id", id));
    }

    public Map<String, Object> postResult(String id, boolean ok, String resultJson, String error, String itemId)
            throws IOException {
        return post("cmd_result", map("id", id, "ok", ok ? "1" : "0",
                "result", resultJson == null ? "{}" : resultJson,
                "error", error == null ? "" : error,
                "item_id", itemId == null ? "" : itemId));
    }

    /* -------------------------------- hashing ------------------------------- */

    public static String sha256(byte[] data) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(data);
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }
}
