package com.github.catvod.spider;

import com.github.catvod.crawler.Spider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URL;
import java.net.URLEncoder;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * 可可影视（迁移自 E:\GitHub\XHYSosc\py\可可影视.py）
 *
 * 运行环境约束：宿主 jar 里只有 com.github.catvod.crawler.*，
 * 宿主 APK 不带 org.jsoup、不带 bean 包，因此本类只使用
 * JDK 自带的 HttpURLConnection + 正则解析 + org.json 手工拼 JSON，
 * 不使用 jsoup / okhttp / bean，保证 Android 4.4+ 与任意 TVBox 分支都能跑。
 */
public class Keke extends Spider {

    private static final String SITE = "https://103.51.147.112:51120";
    private static final String RES_HOST = "https://vres.zyxpedu.com";
    private static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";
    private static final String MARK = "\u661F\u6CB3";

    private static final Pattern P_TOKEN = Pattern.compile("name=\"t\" value=\"([^\"]+)\"");
    private static final Pattern P_HREF = Pattern.compile("href=\"(/detail/(\\d+)\\.html)\"");
    private static final Pattern P_TITLE_ITEM = Pattern.compile("class=\"v-item-title\"[^>]*>([^<]+)<");
    private static final Pattern P_TITLE_SEARCH = Pattern.compile("alt=\"([^\"]+)\"");
    private static final Pattern P_DATA_ORIGIN = Pattern.compile("data-original=\"([^\"]+)\"");
    private static final Pattern P_NOTE = Pattern.compile("class=\"v-item-bottom\"[^>]*>[\\s\\S]{0,200}?<span[^>]*>([^<]*)<");
    private static final Pattern P_PAGE_TITLE = Pattern.compile("<title>(.+?)</title>", Pattern.DOTALL);
    private static final Pattern P_OG_IMG = Pattern.compile("<meta[^>]+property=\"og:image\"[^>]+content=\"([^\"]+)\"");
    private static final Pattern P_OG_IMG2 = Pattern.compile("<meta[^>]+content=\"([^\"]+)\"[^>]+property=\"og:image\"");
    private static final Pattern P_DESC = Pattern.compile("<meta[^>]+name=\"description\"[^>]+content=\"([^\"]+)\"");
    private static final Pattern P_EP1 = Pattern.compile("<a[^>]+href=\"(/play/\\d+-(\\d+)-(\\d+)\\.html)\"[^>]+class=\"episode-item\"[^>]*>(.*?)</a>", Pattern.DOTALL);
    private static final Pattern P_EP2 = Pattern.compile("<a[^>]+class=\"episode-item\"[^>]+href=\"(/play/\\d+-(\\d+)-(\\d+)\\.html)\"[^>]*>(.*?)</a>", Pattern.DOTALL);
    private static final Pattern P_LABEL = Pattern.compile("class=\"source-item-label\"[^>]*>([^<]+)<");
    private static final Pattern P_SRC1 = Pattern.compile("src:\\s*[\"']([^\"']+\\.(?:m3u8|mp4)[^\"']*)[\"']");
    private static final Pattern P_SRC2 = Pattern.compile("\"url\"\\s*:\\s*\"([^\"]+\\.(?:m3u8|mp4)[^\"]*)\"");
    private static final Pattern P_SRC3 = Pattern.compile("url\\s*:\\s*'([^']+\\.(?:m3u8|mp4)[^']*)'");
    private static final Pattern P_ANY = Pattern.compile("https?://[^\\s\"'<>]+\\.(?:m3u8|mp4)[^\\s\"'<>]*");
    private static final Pattern P_TAG = Pattern.compile("<[^>]+>");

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

    /**
     * Android 4.4(API19) 的 TLSv1.2 是「支持但默认不启用」（API20 起才默认开），
     * 而本站在 2026-12 实测只握手 TLSv1.2（TLS1.0/1.1/1.3 均失败），
     * 所以必须把 socket 的启用协议显式改成「全部 TLS」（剔除 SSLv3），
     * 否则 4.4 盒子会直接收不到数据。
     */
    private static SSLSocketFactory tls12Factory(final SSLSocketFactory base) {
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

    private String get(String url) {
        HttpURLConnection conn = null;
        try {            conn = (HttpURLConnection) new URL(url).openConnection();
            if (conn instanceof HttpsURLConnection) {
                SSLContext context = trustAll();
                if (context != null) {
                    ((HttpsURLConnection) conn).setSSLSocketFactory(tls12Factory(context.getSocketFactory()));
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
            conn.setRequestProperty("Referer", SITE + "/");
            conn.setRequestProperty("Accept", "text/html,application/xhtml+xml,*/*");
            conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9");
            int code = conn.getResponseCode();
            InputStream is = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            if (is == null) return "";
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = is.read(buffer)) != -1) bos.write(buffer, 0, read);
            is.close();
            String charset = "UTF-8";
            String contentType = conn.getContentType();
            if (contentType != null) {
                int idx = contentType.toLowerCase().indexOf("charset=");
                if (idx >= 0) {
                    charset = contentType.substring(idx + 8).trim();
                    int end = charset.indexOf(';');
                    if (end > 0) charset = charset.substring(0, end);
                }
            }
            try {
                String body = new String(bos.toByteArray(), charset);
                android.util.Log.i("KekeSpider", "GET " + url + " code=" + code + " len=" + body.length());
                return body;
            } catch (Exception e) {
                return new String(bos.toByteArray(), "UTF-8");
            }
        } catch (Exception e) {
            android.util.Log.i("KekeSpider", "GET " + url + " ERROR " + e.getClass().getSimpleName() + ": " + e.getMessage());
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

    private String strip(String html) {
        if (html == null) return "";
        String text = P_TAG.matcher(html).replaceAll(" ");
        text = text.replace("&nbsp;", " ").replace("&amp;", "&").replace("&quot;", "\"")
                .replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">");
        return text.replaceAll("\\s+", " ").trim();
    }

    private List<String> blocks(String html, String marker) {
        List<String> list = new ArrayList<>();
        if (html == null || html.isEmpty()) return list;
        int index = 0;
        while (true) {
            int start = html.indexOf(marker, index);
            if (start < 0) break;
            int next = html.indexOf(marker, start + marker.length());
            if (next < 0) next = Math.min(html.length(), start + 4000);
            list.add(html.substring(start, next));
            index = next;
        }
        return list;
    }

    /**
     * 按 class 标记切块，但把块起点前移到外层的 &lt;a ...&gt; 开始标签。
     * 搜索结果里 href 写在 class 之前（&lt;a href="/detail/1.html" class="search-result-item"&gt;），
     * 直接按标记切会把上一项的 href 配给下一项，导致点第 1 条打开第 2 条的内容。
     */
    private List<String> anchorBlocks(String html, String marker) {
        List<String> list = new ArrayList<>();
        if (html == null || html.isEmpty()) return list;
        int index = 0;
        while (true) {
            int start = html.indexOf(marker, index);
            if (start < 0) break;
            int tagStart = html.lastIndexOf("<a", start);
            if (tagStart < 0) tagStart = start;
            int next = html.indexOf(marker, start + marker.length());
            int end = next < 0 ? Math.min(html.length(), start + 4000) : next;
            list.add(html.substring(tagStart, end));
            index = end;
        }
        return list;
    }

    private String group(Pattern pattern, String text) {
        Matcher matcher = pattern.matcher(text);
        return matcher.find() ? matcher.group(1) : "";
    }

    private String getVid(String url) {
        if (url == null || url.isEmpty()) return "";
        Matcher m = Pattern.compile("/detail/(\\d+)\\.html").matcher(url);
        if (m.find()) return m.group(1);
        m = Pattern.compile("/play/(\\d+)-").matcher(url);
        if (m.find()) return m.group(1);
        return "";
    }

    private String fixPic(String pic) {
        if (pic == null || pic.isEmpty()) return "";
        if (pic.startsWith("//")) return "https:" + pic;
        if (pic.startsWith("/")) return RES_HOST + pic;
        return pic;
    }

    private String join(List<String> list, String sep) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(sep);
            sb.append(list.get(i));
        }
        return sb.toString();
    }

    private JSONObject item(String id, String name) throws Exception {
        JSONObject object = new JSONObject();
        object.put("type_id", id);
        object.put("type_name", name);
        return object;
    }

    // ---------------- 解析 ----------------

    private JSONArray parseList(String html) throws Exception {
        JSONArray list = new JSONArray();
        for (String block : blocks(html, "class=\"module-item\"")) {
            String href = group(P_HREF, block);
            String vid = getVid(href);
            if (vid.isEmpty()) continue;

            String title = "";
            Matcher tm = P_TITLE_ITEM.matcher(block);
            while (tm.find()) {
                String text = tm.group(1).trim();
                if (!text.isEmpty() && !text.contains("kekys.com")) {
                    title = text;
                    break;
                }
            }
            if (title.isEmpty()) continue;

            String pic = "";
            Matcher pm = P_DATA_ORIGIN.matcher(block);
            while (pm.find()) {
                String src = pm.group(1);
                if (src.isEmpty() || src.contains("placeholder") || src.contains("noneCoverImg")) continue;
                pic = fixPic(src);
                break;
            }

            JSONObject vod = new JSONObject();
            vod.put("vod_id", vid);
            vod.put("vod_name", title);
            vod.put("vod_pic", pic);
            vod.put("vod_remarks", group(P_NOTE, block).trim());
            list.put(vod);
        }
        return list;
    }

    // ---------------- 接口 ----------------

    @Override
    public String homeContent(boolean filter) throws Exception {
        JSONArray classes = new JSONArray();
        classes.put(item("1", "电影"));
        classes.put(item("2", "连续剧"));
        classes.put(item("3", "动漫"));
        classes.put(item("4", "综艺纪录"));
        classes.put(item("6", "短剧"));

        JSONArray list = parseList(get(SITE + "/channel/1.html"));
        JSONArray cut = new JSONArray();
        for (int i = 0; i < list.length() && i < 24; i++) cut.put(list.getJSONObject(i));

        JSONObject result = new JSONObject();
        result.put("class", classes);
        result.put("list", cut);
        return result.toString();
    }

    @Override
    public String categoryContent(String tid, String pg, boolean filter, HashMap<String, String> extend) throws Exception {
        int page = 1;
        try {
            page = Integer.parseInt(pg);
        } catch (Exception ignored) {
        }
        JSONArray list = parseList(get(SITE + "/channel/" + tid + ".html?page=" + page));

        JSONObject result = new JSONObject();
        result.put("page", page);
        result.put("pagecount", list.length() > 0 ? page + 1 : page);
        result.put("limit", list.length());
        result.put("total", list.length());
        result.put("list", list);
        return result.toString();
    }

    @Override
    public String detailContent(List<String> ids) throws Exception {
        if (ids == null || ids.isEmpty()) return emptyDetail();
        String vid = ids.get(0);
        String html = get(SITE + "/detail/" + vid + ".html");
        if (html.isEmpty()) return emptyDetail();

        String name = "";
        Matcher m = P_PAGE_TITLE.matcher(html);
        if (m.find()) {
            name = m.group(1);
            int idx = name.indexOf('-');
            if (idx > 0) name = name.substring(0, idx);
            name = name.trim();
        }

        String pic = group(P_OG_IMG, html);
        if (pic.isEmpty()) pic = group(P_OG_IMG2, html);
        if (pic.isEmpty()) {
            Matcher pm = P_DATA_ORIGIN.matcher(html);
            while (pm.find()) {
                String src = pm.group(1);
                if (src.isEmpty() || src.contains("placeholder")) continue;
                pic = src;
                break;
            }
        }
        pic = fixPic(pic);

        String desc = strip(group(P_DESC, html));

        LinkedHashMap<String, List<String>> episodes = new LinkedHashMap<>();
        Matcher ep = P_EP1.matcher(html);
        boolean found = ep.find();
        if (!found) {
            ep = P_EP2.matcher(html);
            found = ep.find();
        }
        if (found) {
            do {
                String href = ep.group(1);
                String sid = ep.group(2);
                String text = strip(ep.group(4));
                if (text.isEmpty()) continue;
                List<String> items = episodes.get(sid);
                if (items == null) {
                    items = new ArrayList<>();
                    episodes.put(sid, items);
                }
                items.add(text + "$" + href);
            } while (ep.find());
        }

        List<String> labels = new ArrayList<>();
        Matcher lm = P_LABEL.matcher(html);
        while (lm.find()) {
            String label = lm.group(1).trim();
            if (!label.isEmpty()) labels.add(label);
        }

        List<String> from = new ArrayList<>();
        List<String> url = new ArrayList<>();
        int index = 0;
        for (Map.Entry<String, List<String>> entry : episodes.entrySet()) {
            String lineName = index < labels.size() ? labels.get(index) : ("线路" + entry.getKey());
            index++;
            if ("4K".equals(lineName)) continue;
            if (entry.getValue().isEmpty()) continue;
            from.add(lineName);
            url.add(join(entry.getValue(), "#"));
        }

        JSONObject vod = new JSONObject();
        vod.put("vod_id", vid);
        vod.put("vod_name", name);
        vod.put("vod_pic", pic);
        vod.put("vod_content", desc);
        vod.put("vod_director", MARK);
        vod.put("vod_play_from", join(from, "$$$"));
        vod.put("vod_play_url", join(url, "$$$"));

        JSONArray list = new JSONArray();
        list.put(vod);
        JSONObject result = new JSONObject();
        result.put("list", list);
        return result.toString();
    }

    private String emptyDetail() throws Exception {
        JSONObject result = new JSONObject();
        result.put("list", new JSONArray());
        return result.toString();
    }

    @Override
    public String playerContent(String flag, String id, List<String> vipFlags) throws Exception {
        String playUrl = id.startsWith("http") ? id : SITE + id;
        String html = get(playUrl);
        String videoUrl = "";
        if (!html.isEmpty()) {
            videoUrl = group(P_SRC1, html);
            if (videoUrl.isEmpty()) videoUrl = group(P_SRC2, html);
            if (videoUrl.isEmpty()) videoUrl = group(P_SRC3, html);
            if (videoUrl.isEmpty()) videoUrl = group(P_ANY, html);
        }

        JSONObject header = new JSONObject();
        header.put("User-Agent", UA);
        header.put("Referer", SITE + "/");

        JSONObject result = new JSONObject();
        if (!videoUrl.isEmpty()) {
            result.put("parse", 0);
            result.put("url", videoUrl);
        } else {
            result.put("parse", 1);
            result.put("url", playUrl);
        }
        result.put("header", header);
        result.put("jx", 0);
        return result.toString();
    }

    @Override
    public String searchContent(String key, boolean quick) throws Exception {
        String keyword = URLEncoder.encode(key, "UTF-8").replace("+", "%20");
        String html = get(SITE + "/search?k=" + keyword);
        String token = group(P_TOKEN, html);
        if (!token.isEmpty()) {
            html = get(SITE + "/search?k=" + keyword + "&t=" + URLEncoder.encode(token, "UTF-8"));
        }

        JSONArray list = new JSONArray();
        for (String block : anchorBlocks(html, "class=\"search-result-item\"")) {
            String href = group(P_HREF, block);
            String vid = getVid(href);
            if (vid.isEmpty()) continue;

            String title = group(P_TITLE_SEARCH, block).trim();
            if (title.isEmpty()) continue;

            String pic = "";
            Matcher pm = P_DATA_ORIGIN.matcher(block);
            while (pm.find()) {
                String src = pm.group(1);
                if (src.isEmpty() || src.contains("placeholder")) continue;
                pic = fixPic(src);
                break;
            }

            JSONObject vod = new JSONObject();
            vod.put("vod_id", vid);
            vod.put("vod_name", title);
            vod.put("vod_pic", pic);
            vod.put("vod_remarks", "");
            list.put(vod);
        }

        JSONObject result = new JSONObject();
        result.put("list", list);
        return result.toString();
    }

    @Override
    public boolean isVideoFormat(String url) {
        if (url == null) return false;
        String u = url.toLowerCase();
        return u.contains(".m3u8") || u.contains(".mp4");
    }

    @Override
    public boolean manualVideoCheck() {
        return false;
    }

    @Override
    public void destroy() {
    }
}
