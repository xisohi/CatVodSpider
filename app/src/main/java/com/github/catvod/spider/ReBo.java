package com.github.catvod.spider;

import com.github.catvod.crawler.Spider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URL;
import java.net.URLEncoder;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * 热播APP（迁移自 E:\GitHub\CatVodSpider\py\热播APP.py）
 *
 * 运行环境约束：宿主 jar 里只有 com.github.catvod.crawler.*，
 * 因此只用 JDK：HttpURLConnection + 手写 multipart + org.json，
 * 不依赖 requests / pyquery / Crypto，Android 4.4+ 可直接跑。
 *
 * 接口特征：全部 POST multipart/form-data，
 * 必带 sign = md5(SECRET + timestamp) 与 timestamp（秒）。
 */
public class ReBo extends Spider {

    private static final String HOST = "http://v.rbotv.cn";
    private static final String UA = "okhttp-okgo/jeasonlzy";
    private static final String SECRET = "7gp0bnd2sr85ydii2j32pcypscoc4w6c7g5spl";

    private static SSLContext sslContext;

    @Override
    public void init(android.content.Context context) {
    }

    // ---------------- 网络 ----------------

    private static synchronized SSLContext trustAll() {
        if (sslContext != null) return sslContext;
        try {
            TrustManager[] trust = new TrustManager[]{new X509TrustManager() {
                @Override
                public void checkClientTrusted(X509Certificate[] chain, String authType) {
                }

                @Override
                public void checkServerTrusted(X509Certificate[] chain, String authType) {
                }

                @Override
                public X509Certificate[] getAcceptedIssuers() {
                    return new X509Certificate[0];
                }
            }};
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(null, trust, new SecureRandom());
            sslContext = context;
        } catch (Exception ignored) {
        }
        return sslContext;
    }

    /** 4.4 的 TLS1.2 默认不启用，这里全部放开（与 Keke 同款处理） */
    private static SSLSocketFactory tlsFactory(final SSLSocketFactory base) {
        return new SSLSocketFactory() {
            private Socket tune(Socket s) {
                if (s instanceof SSLSocket) {
                    SSLSocket ss = (SSLSocket) s;
                    try {
                        List<String> list = new ArrayList<>();
                        for (String p : ss.getSupportedProtocols()) {
                            if (p != null && p.toUpperCase().startsWith("TLS")) list.add(p);
                        }
                        if (!list.isEmpty()) ss.setEnabledProtocols(list.toArray(new String[0]));
                    } catch (Throwable ignored) {
                    }
                }
                return s;
            }

            @Override
            public String[] getDefaultCipherSuites() {
                return base.getDefaultCipherSuites();
            }

            @Override
            public String[] getSupportedCipherSuites() {
                return base.getSupportedCipherSuites();
            }

            @Override
            public Socket createSocket() throws IOException {
                return tune(base.createSocket());
            }

            @Override
            public Socket createSocket(Socket s, String host, int port, boolean autoClose) throws IOException {
                return tune(base.createSocket(s, host, port, autoClose));
            }

            @Override
            public Socket createSocket(String host, int port) throws IOException {
                return tune(base.createSocket(host, port));
            }

            @Override
            public Socket createSocket(String host, int port, InetAddress localHost, int localPort) throws IOException {
                return tune(base.createSocket(host, port, localHost, localPort));
            }

            @Override
            public Socket createSocket(InetAddress host, int port) throws IOException {
                return tune(base.createSocket(host, port));
            }

            @Override
            public Socket createSocket(InetAddress address, int port, InetAddress localAddress, int localPort) throws IOException {
                return tune(base.createSocket(address, port, localAddress, localPort));
            }
        };
    }

    private static void prepare(HttpURLConnection conn) {
        if (conn instanceof HttpsURLConnection) {
            SSLContext context = trustAll();
            if (context != null) {
                ((HttpsURLConnection) conn).setSSLSocketFactory(tlsFactory(context.getSocketFactory()));
                ((HttpsURLConnection) conn).setHostnameVerifier(new HostnameVerifier() {
                    @Override
                    public boolean verify(String hostname, SSLSession session) {
                        return true;
                    }
                });
            }
        }
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(20000);
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("User-Agent", UA);
        conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.8");
    }

    private String read(InputStream is) {
        if (is == null) return "";
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int len;
            while ((len = is.read(buffer)) != -1) bos.write(buffer, 0, len);
            is.close();
            return new String(bos.toByteArray(), "UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    private String get(String url) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            prepare(conn);
            int code = conn.getResponseCode();
            return read(code >= 400 ? conn.getErrorStream() : conn.getInputStream());
        } catch (Exception e) {
            return "";
        } finally {
            if (conn != null) {
                try {
                    conn.disconnect();
                } catch (Exception ignored) {
                }
            }
        }
    }

    /** 全部接口：POST multipart/form-data，附带 sign + timestamp */
    private String post(String path, LinkedHashMap<String, String> fields) {
        HttpURLConnection conn = null;
        try {
            LinkedHashMap<String, String> all = new LinkedHashMap<>();
            if (fields != null) all.putAll(fields);
            String ts = String.valueOf(System.currentTimeMillis() / 1000);
            all.put("sign", md5(SECRET + ts));
            all.put("timestamp", ts);

            String boundary = "----ReBo" + System.currentTimeMillis();
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            for (Map.Entry<String, String> entry : all.entrySet()) {
                String key = entry.getKey() == null ? "" : entry.getKey();
                String value = entry.getValue() == null ? "" : entry.getValue();
                body.write(("--" + boundary + "\r\n").getBytes("UTF-8"));
                body.write(("Content-Disposition: form-data; name=\"" + key + "\"\r\n\r\n").getBytes("UTF-8"));
                body.write(value.getBytes("UTF-8"));
                body.write("\r\n".getBytes("UTF-8"));
            }
            // 原脚本总是带一个空名字段
            body.write(("--" + boundary + "\r\n").getBytes("UTF-8"));
            body.write("Content-Disposition: form-data; name=\"\"\r\n\r\n\r\n".getBytes("UTF-8"));
            body.write(("--" + boundary + "--\r\n").getBytes("UTF-8"));
            byte[] data = body.toByteArray();

            conn = (HttpURLConnection) new URL(HOST + path).openConnection();
            prepare(conn);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
            conn.setRequestProperty("Content-Length", String.valueOf(data.length));
            OutputStream os = conn.getOutputStream();
            os.write(data);
            os.flush();
            os.close();
            int code = conn.getResponseCode();
            String text = read(code >= 400 ? conn.getErrorStream() : conn.getInputStream());
            android.util.Log.i("ReBoSpider", "POST " + path + " code=" + code + " len=" + text.length());
            return text;
        } catch (Exception e) {
            android.util.Log.i("ReBoSpider", "POST " + path + " ERROR " + e.getClass().getSimpleName() + ": " + e.getMessage());
            return "";
        } finally {
            if (conn != null) {
                try {
                    conn.disconnect();
                } catch (Exception ignored) {
                }
            }
        }
    }

    // ---------------- 工具 ----------------

    private static String md5(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] bytes = md.digest(text.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : bytes) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private static String b64(String text) {
        try {
            return android.util.Base64.encodeToString(text.getBytes("UTF-8"), android.util.Base64.NO_WRAP);
        } catch (Exception e) {
            return "";
        }
    }

    private static String d64(String text) {
        try {
            return new String(android.util.Base64.decode(text, android.util.Base64.NO_WRAP), "UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    private static String strip(String html) {
        if (html == null) return "";
        String text = html.replaceAll("(?is)<br\\s*/?>", "\n").replaceAll("<[^>]+>", "");
        text = text.replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"");
        return text.trim();
    }

    private static String str(JSONObject obj, String key) {
        if (obj == null) return "";
        String value = obj.optString(key, "");
        return "null".equals(value) ? "" : value;
    }

    /** 列表项统一映射 */
    private JSONArray getv(JSONArray data) {
        JSONArray videos = new JSONArray();
        if (data == null) return videos;
        for (int i = 0; i < data.length(); i++) {
            JSONObject item = data.optJSONObject(i);
            if (item == null) continue;
            String id = str(item, "vod_id");
            if (id.isEmpty() || "0".equals(id)) continue;
            try {
                JSONObject vod = new JSONObject();
                vod.put("vod_id", id);
                vod.put("vod_name", str(item, "vod_name"));
                String pic = str(item, "vod_pic");
                if (pic.isEmpty()) pic = str(item, "vod_pic_thumb");
                vod.put("vod_pic", pic);
                vod.put("vod_year", str(item, "tag"));
                vod.put("vod_remarks", str(item, "vod_remarks"));
                videos.put(vod);
            } catch (Exception ignored) {
            }
        }
        return videos;
    }

    // ---------------- 接口 ----------------

    @Override
    public String homeContent(boolean filter) throws Exception {
        String text = post("/v3/type/top_type", null);
        JSONObject result = new JSONObject();
        JSONArray classes = new JSONArray();
        JSONObject filters = new JSONObject();
        JSONObject data = new JSONObject(text).optJSONObject("data");
        JSONArray list = data == null ? null : data.optJSONArray("list");
        if (list != null) {
            for (int i = 0; i < list.length(); i++) {
                JSONObject item = list.optJSONObject(i);
                if (item == null) continue;
                JSONObject cls = new JSONObject();
                cls.put("type_name", str(item, "type_name"));
                cls.put("type_id", str(item, "type_id"));
                classes.put(cls);

                JSONArray groups = new JSONArray();
                Iterator<String> keys = item.keys();
                while (keys.hasNext()) {
                    String key = keys.next();
                    JSONArray arr = item.optJSONArray(key);
                    if (arr == null || arr.length() <= 2) continue;
                    JSONArray values = new JSONArray();
                    for (int j = 0; j < arr.length(); j++) {
                        String v = arr.optString(j, "").trim();
                        if (v.isEmpty() || "全部".equals(v)) continue;
                        JSONObject one = new JSONObject();
                        one.put("n", v);
                        one.put("v", v);
                        values.put(one);
                    }
                    if (values.length() == 0) continue;
                    JSONObject group = new JSONObject();
                    group.put("name", key);
                    group.put("key", key);
                    group.put("value", values);
                    groups.put(group);
                }
                if (groups.length() > 0) filters.put(str(item, "type_id"), groups);
            }
        }
        result.put("class", classes);
        result.put("filters", filters);
        return result.toString();
    }

    @Override
    public String homeVideoContent() throws Exception {
        String text = post("/v3/type/tj_vod", null);
        JSONArray merged = new JSONArray();
        JSONObject data = new JSONObject(text).optJSONObject("data");
        if (data != null) {
            JSONArray cai = data.optJSONArray("cai");
            JSONArray loop = data.optJSONArray("loop");
            JSONArray all = getv(cai);
            for (int i = 0; i < all.length(); i++) merged.put(all.get(i));
            JSONArray all2 = getv(loop);
            for (int i = 0; i < all2.length(); i++) merged.put(all2.get(i));
        }
        JSONObject result = new JSONObject();
        result.put("list", merged);
        return result.toString();
    }

    @Override
    public String categoryContent(String tid, String pg, boolean filter, HashMap<String, String> extend) throws Exception {
        LinkedHashMap<String, String> fields = new LinkedHashMap<>();
        fields.put("type_id", tid);
        fields.put("limit", "12");
        fields.put("page", pg);
        if (extend != null) {
            for (Map.Entry<String, String> entry : extend.entrySet()) {
                String key = entry.getKey();
                String value = entry.getValue();
                if (key == null || value == null || value.isEmpty()) continue;
                if ("extend".equals(key)) key = "class"; // 原脚本的字段改名
                fields.put(key, value);
            }
        }
        String text = post("/v3/home/type_search", fields);
        JSONObject data = new JSONObject(text).optJSONObject("data");
        JSONObject result = new JSONObject();
        result.put("list", getv(data == null ? null : data.optJSONArray("list")));
        result.put("page", Integer.parseInt(pg));
        result.put("pagecount", 9999);
        result.put("limit", 90);
        result.put("total", 999999);
        return result.toString();
    }

    @Override
    public String detailContent(List<String> ids) throws Exception {
        LinkedHashMap<String, String> fields = new LinkedHashMap<>();
        fields.put("vod_id", ids.get(0));
        String text = post("/v3/home/vod_details", fields);
        JSONObject data = new JSONObject(text).optJSONObject("data");
        JSONObject vod = new JSONObject();
        if (data != null) {
            vod.put("vod_id", ids.get(0));
            vod.put("vod_name", str(data, "vod_name"));
            vod.put("type_name", str(data, "type_name"));
            vod.put("vod_year", str(data, "vod_year"));
            vod.put("vod_area", str(data, "vod_area"));
            vod.put("vod_remarks", str(data, "vod_remarks"));
            vod.put("vod_actor", str(data, "vod_actor"));
            vod.put("vod_director", str(data, "vod_director"));
            String content = str(data, "vod_content");
            vod.put("vod_content", content.isEmpty() ? "无" : strip(content));

            List<String> from = new ArrayList<>();
            List<String> groups = new ArrayList<>();
            JSONArray playList = data.optJSONArray("vod_play_list");
            if (playList != null) {
                for (int i = 0; i < playList.length(); i++) {
                    JSONObject line = playList.optJSONObject(i);
                    if (line == null) continue;
                    JSONArray urls = line.optJSONArray("urls");
                    if (urls == null || urls.length() == 0) continue;
                    String flag = str(line, "flag");
                    String referer = str(line, "referer");
                    String ua = str(line, "ua");
                    Object parseRaw = line.opt("parse_urls");
                    String parse = "";
                    if (parseRaw instanceof JSONArray) {
                        parse = ((JSONArray) parseRaw).optString(0, "");
                    } else if (parseRaw != null) {
                        parse = String.valueOf(parseRaw);
                    }

                    List<String> items = new ArrayList<>();
                    for (int j = 0; j < urls.length(); j++) {
                        JSONObject u = urls.optJSONObject(j);
                        if (u == null) continue;
                        String name = str(u, "name");
                        String url = str(u, "url");
                        if (url.isEmpty()) continue;
                        JSONObject payload = new JSONObject();
                        payload.put("url", url);
                        payload.put("p", parse);
                        payload.put("r", referer);
                        payload.put("u", ua);
                        items.add(name + "$" + b64(payload.toString()));
                    }
                    if (items.isEmpty()) continue;
                    from.add("线路" + (from.size() + 1) + "(" + flag + ")");
                    groups.add(join(items, "#"));
                }
            }
            vod.put("vod_play_from", join(from, "$$$"));
            vod.put("vod_play_url", join(groups, "$$$"));
        }
        JSONObject result = new JSONObject();
        JSONArray list = new JSONArray();
        list.put(vod);
        result.put("list", list);
        return result.toString();
    }

    @Override
    public String searchContent(String key, boolean quick) throws Exception {
        return searchContent(key, quick, "1");
    }

    @Override
    public String searchContent(String key, boolean quick, String pg) throws Exception {
        LinkedHashMap<String, String> fields = new LinkedHashMap<>();
        fields.put("limit", "12");
        fields.put("page", pg == null || pg.isEmpty() ? "1" : pg);
        fields.put("keyword", key);
        String text = post("/v3/home/search", fields);
        JSONObject data = new JSONObject(text).optJSONObject("data");
        JSONObject result = new JSONObject();
        result.put("list", getv(data == null ? null : data.optJSONArray("list")));
        result.put("page", pg == null || pg.isEmpty() ? 1 : Integer.parseInt(pg));
        return result.toString();
    }

    @Override
    public String playerContent(String flag, String id, List<String> vipFlags) throws Exception {
        JSONObject payload;
        try {
            payload = new JSONObject(d64(id));
        } catch (Exception e) {
            payload = new JSONObject();
            payload.put("url", id);
        }
        String url = str(payload, "url");
        String parse = str(payload, "p");

        JSONObject header = new JSONObject();
        String referer = str(payload, "r");
        String ua = str(payload, "u");
        if (!referer.isEmpty()) header.put("Referer", referer);
        if (!ua.isEmpty()) header.put("User-Agent", ua);

        JSONObject result = new JSONObject();
        // 已经是直链，直接播
        if (url.startsWith("http") || url.startsWith("magnet")) {
            result.put("parse", 0);
            result.put("url", url);
            result.put("header", header);
            return result.toString();
        }

        // 自定义 token：走站点给的解析接口，同步取回直链
        if (!parse.isEmpty()) {
            String api = parse + URLEncoder.encode(url, "UTF-8");
            String text = get(api);
            String playUrl = "";
            try {
                JSONObject json = new JSONObject(text);
                playUrl = json.optString("url", "");
                if (playUrl.isEmpty()) {
                    JSONObject data = json.optJSONObject("data");
                    if (data != null) playUrl = data.optString("url", "");
                }
            } catch (Exception ignored) {
            }
            if (!playUrl.isEmpty()) {
                result.put("parse", 0);
                result.put("url", playUrl);
                result.put("header", header);
                return result.toString();
            }
        }

        result.put("parse", 1);
        result.put("url", url);
        result.put("header", header);
        result.put("jx", 1);
        return result.toString();
    }

    private static String join(List<String> list, String sep) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(sep);
            sb.append(list.get(i));
        }
        return sb.toString();
    }
}
