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
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
 * 麦田影院（迁移自 E:\GitHub\CatVodSpider\py\麦田影院.py）
 *
 * 与原脚本的差别：
 * 1. 原脚本用 pyquery 找 .vod-playerUrl[data-form] / .vod_data / h1.player-title-link，
 *    这套站点实际结构已变（选项卡是 a.swiper-slide、播放配置是 var player_data、影片参数在 li>em 里），
 *    这里按真实结构重写；
 * 2. 原脚本搜索走 /vodsearch/ 会被验证码拦住，改用站点自带的
 *    /index.php/ajax/suggest?mid=1&wd= 接口（JSON，无验证码，自带封面）；
 * 3. playerContent 原本就取 player_aaaa，这里变量名是 player_data，并保留
 *    Referer=播放页 的关键头；NBY 源是加密令牌（站点自己也不给解析地址），放最后并回退 parse=1。
 *
 * 纯 JDK：HttpURLConnection + 正则 + org.json，无第三方依赖，Android 4.4+ 可用。
 */
public class MaiTian extends Spider {

    private static final String HOST = "https://www.mtyy1.com";
    private static final String UA = "Mozilla/5.0 (Linux; Android 11; MI 11 Build/RKQ1.201022.002; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/92.0.4515.159 Mobile Safari/537.36 TVBox/1.0";
    private static final String PLAY_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/96.0.4664.110 Safari/537.36";

    private static final Pattern P_BOX = Pattern.compile("<div class=\"public-list-box[^\"]*\">");
    private static final Pattern P_NAV = Pattern.compile("<a[^>]+href=\"/vodtype/(\\d+)\\.html\"[^>]*>([\\s\\S]*?)</a>");
    private static final Pattern P_TABS = Pattern.compile("<a class=\"swiper-slide\"><i[^>]*></i>(?:&nbsp;)?([^<]*)");
    private static final Pattern P_EPS = Pattern.compile("<div class=\"anthology-list-box[^\"]*\"><div><ul class=\"anthology-list-play[^\"]*\">([\\s\\S]*?)</ul>");
    private static final Pattern P_PLAYER = Pattern.compile("var\\s+player_data\\s*=\\s*(\\{[\\s\\S]*?\\})\\s*</script>");

    private static SSLContext sslContext;

    @Override
    public void init(android.content.Context context) {
    }

    // ---------------- 网络（4.4 需要强制启用 TLS1.2） ----------------

    private static synchronized SSLContext trustAll() {
        if (sslContext != null) return sslContext;
        try {
            TrustManager[] trust = new TrustManager[]{new X509TrustManager() {
                public void checkClientTrusted(X509Certificate[] chain, String authType) {
                }

                public void checkServerTrusted(X509Certificate[] chain, String authType) {
                }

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

            public String[] getDefaultCipherSuites() {
                return base.getDefaultCipherSuites();
            }

            public String[] getSupportedCipherSuites() {
                return base.getSupportedCipherSuites();
            }

            public Socket createSocket() throws IOException {
                return tune(base.createSocket());
            }

            public Socket createSocket(Socket s, String host, int port, boolean autoClose) throws IOException {
                return tune(base.createSocket(s, host, port, autoClose));
            }

            public Socket createSocket(String host, int port) throws IOException {
                return tune(base.createSocket(host, port));
            }

            public Socket createSocket(String host, int port, InetAddress lh, int lp) throws IOException {
                return tune(base.createSocket(host, port, lh, lp));
            }

            public Socket createSocket(InetAddress host, int port) throws IOException {
                return tune(base.createSocket(host, port));
            }

            public Socket createSocket(InetAddress address, int port, InetAddress la, int lp) throws IOException {
                return tune(base.createSocket(address, port, la, lp));
            }
        };
    }

    private String get(String url, String referer) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            if (conn instanceof HttpsURLConnection) {
                SSLContext context = trustAll();
                if (context != null) {
                    ((HttpsURLConnection) conn).setSSLSocketFactory(tlsFactory(context.getSocketFactory()));
                    ((HttpsURLConnection) conn).setHostnameVerifier(new HostnameVerifier() {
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
            conn.setRequestProperty("Referer", referer == null || referer.isEmpty() ? HOST + "/" : referer);
            conn.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8");
            conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9");
            int code = conn.getResponseCode();
            InputStream is = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            if (is == null) return "";
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int len;
            while ((len = is.read(buffer)) != -1) bos.write(buffer, 0, len);
            is.close();
            String text = new String(bos.toByteArray(), "UTF-8");
            android.util.Log.i("MaiTianSpider", "GET " + url + " code=" + code + " len=" + text.length());
            return text;
        } catch (Exception e) {
            android.util.Log.i("MaiTianSpider", "GET " + url + " ERROR " + e.getClass().getSimpleName() + ": " + e.getMessage());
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

    private static String match(String text, Pattern pattern) {
        if (text == null) return "";
        Matcher m = pattern.matcher(text);
        return m.find() ? (m.groupCount() > 0 && m.group(1) != null ? m.group(1) : "") : "";
    }

    private static String decode(String text) {
        if (text == null) return "";
        String s = text;
        for (int i = 0; i < 2; i++) {
            s = s.replace("&amp;", "&").replace("&nbsp;", " ").replace("&quot;", "\"")
                    .replace("&lt;", "<").replace("&gt;", ">").replace("&#39;", "'");
        }
        return s;
    }

    private static String clean(String text) {
        if (text == null) return "";
        String s = text.replaceAll("<[^>]*>", " ");
        s = decode(s);
        return s.replaceAll("\\s+", " ").trim();
    }

    private static String fix(String url) {
        if (url == null || url.isEmpty()) return "";
        if (url.startsWith("//")) return "https:" + url;
        if (url.startsWith("/")) return HOST + url;
        return url;
    }

    private static String join(List<String> list, String sep) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(sep);
            sb.append(list.get(i));
        }
        return sb.toString();
    }

    /** 影片参数区：<li><em class="cor4">主演：</em>...内容...</li> */
    private static String li(String html, String key) {
        String value = match(html, Pattern.compile("<em class=\"cor4\">" + key + "：</em>([\\s\\S]*?)</li>"));
        return clean(value);
    }

    private JSONArray parseList(String html) {
        JSONArray result = new JSONArray();
        Set<String> seen = new LinkedHashSet<>();
        if (html == null || html.isEmpty()) return result;

        Matcher m = P_BOX.matcher(html);
        List<int[]> spans = new ArrayList<>();
        while (m.find()) spans.add(new int[]{m.start(), m.end()});
        for (int i = 0; i < spans.size(); i++) {
            int start = spans.get(i)[1];
            int end = i + 1 < spans.size() ? spans.get(i + 1)[0] : Math.min(html.length(), start + 3000);
            if (end <= start) continue;
            String chunk = html.substring(start, end);

            String id = match(chunk, Pattern.compile("/voddetail/(\\d+)\\.html"));
            if (id.isEmpty() || seen.contains(id)) continue;

            String pic = match(chunk, Pattern.compile("data-src=\"([^\"]+)\""));
            if (pic.isEmpty()) pic = match(chunk, Pattern.compile("src=\"(https?://[^\"]+)\""));
            if (pic.startsWith("data:")) pic = "";

            String name = clean(match(chunk, Pattern.compile("class=\"public-list-exp\"[^>]*title=\"([^\"]+)\"")));
            if (name.isEmpty()) {
                name = clean(match(chunk, Pattern.compile("class=\"time-title[^\"]*\"[^>]*title=\"([^\"]+)\"")));
            }
            if (name.isEmpty()) continue;
            seen.add(id);

            String remarks = clean(match(chunk, Pattern.compile("class=\"public-list-prb[^\"]*\">([^<]*)<")));
            if (remarks.isEmpty()) remarks = clean(match(chunk, Pattern.compile("class=\"public-prt[^\"]*\">([^<]*)<")));

            try {
                JSONObject vod = new JSONObject();
                vod.put("vod_id", id);
                vod.put("vod_name", name);
                vod.put("vod_pic", fix(pic));
                vod.put("vod_remarks", remarks);
                result.put(vod);
            } catch (Exception ignored) {
            }
        }
        return result;
    }

    // ---------------- 接口 ----------------

    @Override
    public String homeContent(boolean filter) throws Exception {
        String html = get(HOST + "/", null);
        JSONArray classes = new JSONArray();
        Set<String> seen = new LinkedHashSet<>();
        Matcher m = P_NAV.matcher(html);
        while (m.find()) {
            String id = m.group(1);
            String name = clean(m.group(2));
            if (name.isEmpty() || seen.contains(id)) continue;
            seen.add(id);
            try {
                JSONObject cls = new JSONObject();
                cls.put("type_id", id);
                cls.put("type_name", name);
                classes.put(cls);
            } catch (Exception ignored) {
            }
        }
        JSONObject result = new JSONObject();
        result.put("class", classes);
        result.put("list", parseList(html));
        return result.toString();
    }

    @Override
    public String homeVideoContent() throws Exception {
        JSONObject result = new JSONObject();
        result.put("list", parseList(get(HOST + "/", null)));
        return result.toString();
    }

    @Override
    public String categoryContent(String tid, String pg, boolean filter, java.util.HashMap<String, String> extend) throws Exception {
        String url = HOST + "/vodtype/" + tid + ("1".equals(pg) || pg == null || pg.isEmpty() ? ".html" : "-" + pg + ".html");
        JSONObject result = new JSONObject();
        result.put("page", Integer.parseInt(pg == null || pg.isEmpty() ? "1" : pg));
        result.put("pagecount", 9999);
        result.put("limit", 80);
        result.put("total", 999999);
        result.put("list", parseList(get(url, HOST + "/")));
        return result.toString();
    }

    @Override
    public String detailContent(List<String> ids) throws Exception {
        String vid = ids.get(0);
        String detailUrl = vid.startsWith("http") ? vid : HOST + "/voddetail/" + vid + ".html";
        String html = get(detailUrl, HOST + "/");

        String name = clean(match(html, Pattern.compile("片名：</em>\\s*<span>([\\s\\S]*?)</span>")));
        if (name.isEmpty()) name = clean(match(html, Pattern.compile("<title>([^-<]+)")));
        String pic = match(html, Pattern.compile("background-image:\\s*url\\(\\s*['\"]?(https?://[^'\")]+)"));
        String remarks = li(html, "状态");
        if (remarks.isEmpty()) remarks = clean(match(html, Pattern.compile("<span class=\"public-list-prb[^\"]*\">([^<]*)<")));

        // 简介：详情页正文有完整版（div#height_limit），meta description 是被截断的
        String desc = clean(match(html, Pattern.compile("id=\"height_limit\"[^>]*>([\\s\\S]*?)</div>")));
        if (desc.startsWith("描述")) desc = desc.substring(2).trim();
        if (desc.startsWith(":")) desc = desc.substring(1).trim();
        if (desc.isEmpty()) {
            desc = decode(match(html, Pattern.compile("<meta name=\"description\" content=\"([^\"]*)\"")));
            int idx = desc.indexOf("剧情介绍：");
            if (idx >= 0) desc = desc.substring(idx + 5);
            desc = desc.replaceAll("\\s+", " ").trim();
        }

        List<String> tabs = new ArrayList<>();
        String tabArea = "";
        int tabStart = html.indexOf("anthology-tab");
        int boxStart = html.indexOf("anthology-list-box");
        if (tabStart >= 0 && boxStart > tabStart) tabArea = html.substring(tabStart, boxStart);
        Matcher tm = P_TABS.matcher(tabArea);
        while (tm.find()) {
            String t = clean(tm.group(1));
            if (!t.isEmpty()) tabs.add(t);
        }

        List<String> epsBlocks = new ArrayList<>();
        Matcher bm = P_EPS.matcher(html);
        while (bm.find()) epsBlocks.add(bm.group(1));

        List<String> from = new ArrayList<>();
        List<String> groups = new ArrayList<>();
        for (int i = 0; i < epsBlocks.size(); i++) {
            List<String> eps = new ArrayList<>();
            Set<String> seenUrl = new LinkedHashSet<>();
            Matcher em = Pattern.compile("<a[^>]+href=\"([^\"]*?/vodplay/[^\"]+)\"[^>]*>([^<]*)</a>").matcher(epsBlocks.get(i));
            while (em.find()) {
                String u = fix(em.group(1));
                if (u.isEmpty() || seenUrl.contains(u)) continue;
                seenUrl.add(u);
                String t = clean(em.group(2));
                if (t.isEmpty()) t = "播放";
                eps.add(t + "$" + u);
            }
            if (eps.isEmpty()) continue;
            String line = i < tabs.size() ? tabs.get(i) : "线路" + (i + 1);
            from.add(line);
            groups.add(join(eps, "#"));
        }

        // NB 源是加密令牌，站点没有对外解析地址，挪到最后一档，默认选中能播的线路
        List<String> sortedFrom = new ArrayList<>();
        List<String> sortedGroups = new ArrayList<>();
        int nbIndex = -1;
        for (int i = 0; i < from.size(); i++) {
            if (from.get(i).toUpperCase().contains("NB")) {
                nbIndex = i;
                continue;
            }
            sortedFrom.add(from.get(i));
            sortedGroups.add(groups.get(i));
        }
        if (nbIndex >= 0) {
            sortedFrom.add(from.get(nbIndex));
            sortedGroups.add(groups.get(nbIndex));
        }

        if (sortedGroups.isEmpty()) {
            String first = match(html, Pattern.compile("<a[^>]+href=\"([^\"]*?/vodplay/[^\"]+)\""));
            if (!first.isEmpty()) {
                sortedFrom.add("默认源");
                sortedGroups.add("正片$" + fix(first));
            }
        }

        JSONObject vod = new JSONObject();
        vod.put("vod_id", vid);
        vod.put("vod_name", name);
        vod.put("vod_pic", fix(pic));
        vod.put("vod_year", li(html, "年份"));
        vod.put("vod_area", li(html, "地区"));
        vod.put("vod_actor", li(html, "主演"));
        vod.put("vod_director", li(html, "导演"));
        vod.put("vod_content", desc);
        vod.put("vod_remarks", remarks);
        vod.put("vod_play_from", join(sortedFrom, "$$$"));
        vod.put("vod_play_url", join(sortedGroups, "$$$"));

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
        JSONArray videos = new JSONArray();
        try {
            String url = HOST + "/index.php/ajax/suggest?mid=1&wd=" + URLEncoder.encode(key, "UTF-8");
            String text = get(url, HOST + "/");
            JSONObject json = new JSONObject(text);
            JSONArray list = json.optJSONArray("list");
            if (list != null) {
                Set<String> seen = new LinkedHashSet<>();
                for (int i = 0; i < list.length(); i++) {
                    JSONObject item = list.optJSONObject(i);
                    if (item == null) continue;
                    String id = String.valueOf(item.opt("id"));
                    if (id.isEmpty() || "0".equals(id) || seen.contains(id)) continue;
                    seen.add(id);
                    JSONObject vod = new JSONObject();
                    vod.put("vod_id", id);
                    vod.put("vod_name", decode(item.optString("name", "")));
                    vod.put("vod_pic", item.optString("pic", ""));
                    vod.put("vod_remarks", "");
                    videos.put(vod);
                }
            }
        } catch (Exception e) {
            android.util.Log.i("MaiTianSpider", "search ERROR " + e.getMessage());
        }
        JSONObject result = new JSONObject();
        result.put("list", videos);
        result.put("page", 1);
        result.put("pagecount", 1);
        return result.toString();
    }

    @Override
    public String playerContent(String flag, String id, List<String> vipFlags) throws Exception {
        String playUrl = id.startsWith("http") ? id : fix(id);
        JSONObject header = new JSONObject();
        header.put("User-Agent", PLAY_UA);
        header.put("Referer", playUrl);
        header.put("Origin", HOST);

        JSONObject result = new JSONObject();
        String direct = "";
        try {
            String html = get(playUrl, HOST + "/");
            String json = match(html, P_PLAYER);
            if (!json.isEmpty()) {
                JSONObject player = new JSONObject(json);
                direct = player.optString("url", "");
                if (direct.contains("%")) {
                    direct = java.net.URLDecoder.decode(direct, "UTF-8");
                }
                android.util.Log.i("MaiTianSpider", "player from=" + player.optString("from") + " encrypt=" + player.optInt("encrypt", 0));
            }
        } catch (Exception e) {
            android.util.Log.i("MaiTianSpider", "player ERROR " + e.getMessage());
        }

        if (!direct.isEmpty() && direct.startsWith("http")) {
            result.put("parse", 0);
            result.put("url", direct);
            result.put("header", header);
            return result.toString();
        }

        // NB 源是加密令牌，只能回退给宿主处理
        result.put("parse", 1);
        result.put("url", playUrl);
        result.put("header", header);
        return result.toString();
    }

    @Override
    public boolean isVideoFormat(String url) {
        if (url == null) return false;
        return url.matches("(?i).*\\.(m3u8|mp4|flv|avi|mov|rmvb)(\\?.*)?$");
    }

    @Override
    public boolean manualVideoCheck() {
        return false;
    }
}
