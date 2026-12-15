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
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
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
 * 低端影视（迁移自 E:\GitHub\CatVodSpider\py\低端影视.py）
 *
 * 与原脚本的差别：原版 playerContent 一律返回 parse=1 交给宿主嗅探；
 * 这里先把播放页里的 player_aaaa 取出来，encrypt=0 时直接给 parse=0 直链，
 * 取不到才回退 parse=1。纯 JDK（HttpURLConnection + 正则 + org.json），
 * 无第三方依赖，Android 4.4+ 可用。
 */
public class DiDuan extends Spider {

    private static final String HOST = "https://www.ddys24.com";
    private static final String UA = "Mozilla/5.0 (Linux; Android 11; SAMSUNG SM-G973U) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/87.0.4280.141 Mobile Safari/537.36";

    private static final Pattern P_TITLE_H1 = Pattern.compile("<h1[^>]*class=[\"']title[\"'][^>]*>(.*?)</h1>", Pattern.DOTALL);
    private static final Pattern P_TITLE_TAG = Pattern.compile("<title>《?([^《》_]+?)》?");
    private static final Pattern P_PIC = Pattern.compile("<img[^>]+data-original=[\"']([^\"']+)");
    private static final Pattern P_PIC2 = Pattern.compile("<a[^>]+class=[\"'][^\"']*v-thumb[^\"']*[\"'][^>]+data-original=[\"']([^\"']+)");
    private static final Pattern P_REMARKS = Pattern.compile("<span class=[\"']pic-text[^\"']*[\"'][^>]*>(.*?)</span>", Pattern.DOTALL);
    private static final Pattern P_DESC = Pattern.compile("<span class=[\"']detail-content[\"'][^>]*>(.*?)</span>", Pattern.DOTALL);
    private static final Pattern P_DESC2 = Pattern.compile("<span class=[\"']detail-sketch[\"'][^>]*>(.*?)</span>", Pattern.DOTALL);
    private static final Pattern P_META_DESC = Pattern.compile("<meta name=[\"']description[\"'] content=[\"']([^\"']+)");
    private static final Pattern P_ACTOR = Pattern.compile("主演：</span>([\\s\\S]*?)</p>");
    private static final Pattern P_DIRECTOR = Pattern.compile("导演：</span>([\\s\\S]*?)</p>");
    private static final Pattern P_AREA = Pattern.compile("地区：</span>([\\s\\S]*?)<span");
    /** 年份后面紧跟 &nbsp;<span ...>，用 </p> 会一路吃到语言/简介，这里收到下一个标签为止 */
    private static final Pattern P_YEAR = Pattern.compile("年份：</span>([\\s\\S]*?)(?:<span|<br\\s*/?>|</p)");
    private static final Pattern P_BLOCK = Pattern.compile("<div class=\"stui-pannel-ddy1102-cbox b playlist mb\">([\\s\\S]*?)</div>\\s*</div>\\s*</div>");
    private static final Pattern P_BLOCK2 = Pattern.compile("<ul class=\"stui-content_ddy1102-cplaylist clearfix\">([\\s\\S]*?)</ul>");
    private static final Pattern P_H3 = Pattern.compile("<h3 class=[\"']title[\"'][^>]*>(.*?)</h3>", Pattern.DOTALL);
    private static final Pattern P_EP = Pattern.compile("<a[^>]+href=[\"']([^\"']*?/ddvodplay/[^\"']+)[\"'][^>]*>(.*?)</a>", Pattern.DOTALL);
    private static final Pattern P_PLAYER = Pattern.compile("player_aaaa=(\\{[\\s\\S]*?\\})</script>");

    /**
     * 列表项：class 里带 stui-vodlist_ddy1102-cthumb，href/标题/封面都在同一个 a 标签内。
     * 原脚本还有两套更宽松的兜底，这里保留同序号的兜底。
     */
    private static final Pattern P_ITEM = Pattern.compile(
            "<a[^>]+class=[\"'][^\"']*stui-vodlist_ddy1102-cthumb[^\"']*[\"'][^>]+href=[\"']([^\"']*?/ddvoddetail/(\\d+)\\.html)[\"'][^>]*title=[\"']([^\"']+)[\"'][^>]*(?:data-original=[\"']([^\"']+)[\"'])?[\\s\\S]*?</a>",
            Pattern.DOTALL);
    private static final Pattern P_ITEM2 = Pattern.compile(
            "href=[\"']([^\"']*?/ddvoddetail/(\\d+)\\.html)[\"'][^>]*title=[\"']([^\"']+)[\"'][\\s\\S]{0,500}?(?:data-original|src)=[\"']([^\"']+)[\"']",
            Pattern.DOTALL);
    private static final Pattern P_ITEM3 = Pattern.compile(
            "href=[\"']([^\"']*?/ddvoddetail/(\\d+)\\.html)[\"'][^>]*>([\\s\\S]{0,120}?)</a>",
            Pattern.DOTALL);

    private static SSLContext sslContext;

    @Override
    public void init(android.content.Context context) {
    }

    // ---------------- 网络（含 4.4 的 TLS1.2 强制启用） ----------------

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

    private String get(String url) {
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
            conn.setRequestProperty("Referer", HOST + "/");
            conn.setRequestProperty("Origin", HOST);
            conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.8");
            int code = conn.getResponseCode();
            InputStream is = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            if (is == null) return "";
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int len;
            while ((len = is.read(buffer)) != -1) bos.write(buffer, 0, len);
            is.close();
            String text = new String(bos.toByteArray(), "UTF-8");
            android.util.Log.i("DiDuanSpider", "GET " + url + " code=" + code + " len=" + text.length());
            return text;
        } catch (Exception e) {
            android.util.Log.i("DiDuanSpider", "GET " + url + " ERROR " + e.getClass().getSimpleName() + ": " + e.getMessage());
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

    private static String clean(String text) {
        if (text == null) return "";
        String s = text.replaceAll("<[^>]*>", " ");
        s = s.replace("&nbsp;", " ").replace("&amp;", "&").replace("&quot;", "\"")
                .replace("&lt;", "<").replace("&gt;", ">").replace("&#39;", "'");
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

    private JSONArray parseList(String html) {
        JSONArray result = new JSONArray();
        Set<String> seen = new LinkedHashSet<>();
        if (html == null) return result;

        Matcher m = P_ITEM.matcher(html);
        while (m.find()) {
            String vid = m.group(2);
            if (seen.contains(vid)) continue;
            seen.add(vid);
            String block = m.group(0);
            String pic = m.group(4);
            if (pic == null || pic.isEmpty()) pic = match(block, Pattern.compile("data-original=[\"']([^\"']+)"));
            if (pic == null || pic.isEmpty())
                pic = match(block, Pattern.compile("src=[\"']([^\"']+\\.(?:jpg|jpeg|png|webp|gif)[^\"']*)"));
            String name = clean(m.group(3));
            if (name.isEmpty()) continue;
            try {
                JSONObject vod = new JSONObject();
                vod.put("vod_id", vid);
                vod.put("vod_name", name);
                vod.put("vod_pic", fix(pic));
                vod.put("vod_remarks", clean(match(block, P_REMARKS)));
                result.put(vod);
            } catch (Exception ignored) {
            }
        }
        if (result.length() > 0) return result;

        m = P_ITEM2.matcher(html);
        while (m.find()) {
            String vid = m.group(2);
            if (seen.contains(vid)) continue;
            seen.add(vid);
            try {
                JSONObject vod = new JSONObject();
                vod.put("vod_id", vid);
                vod.put("vod_name", clean(m.group(3)));
                vod.put("vod_pic", fix(m.group(4)));
                vod.put("vod_remarks", "");
                result.put(vod);
            } catch (Exception ignored) {
            }
        }
        if (result.length() > 0) return result;

        m = P_ITEM3.matcher(html);
        while (m.find()) {
            String vid = m.group(2);
            if (seen.contains(vid)) continue;
            String name = clean(m.group(3));
            if (name.isEmpty()) continue;
            seen.add(vid);
            try {
                JSONObject vod = new JSONObject();
                vod.put("vod_id", vid);
                vod.put("vod_name", name);
                vod.put("vod_pic", "");
                vod.put("vod_remarks", "");
                result.put(vod);
            } catch (Exception ignored) {
            }
        }
        return result;
    }

    // ---------------- 接口 ----------------

    @Override
    public String homeContent(boolean filter) throws Exception {
        JSONArray classes = new JSONArray();
        String[][] types = {{"1", "电影"}, {"2", "电视剧"}, {"3", "综艺"}, {"4", "动漫"}, {"42", "豆瓣Top250"}};
        for (String[] type : types) {
            JSONObject cls = new JSONObject();
            cls.put("type_id", type[0]);
            cls.put("type_name", type[1]);
            classes.put(cls);
        }
        JSONObject result = new JSONObject();
        result.put("class", classes);
        return result.toString();
    }

    @Override
    public String homeVideoContent() throws Exception {
        JSONObject result = new JSONObject();
        result.put("list", parseList(get(HOST + "/")));
        return result.toString();
    }

    @Override
    public String categoryContent(String tid, String pg, boolean filter, java.util.HashMap<String, String> extend) throws Exception {
        String url = HOST + "/ddvodtype/" + tid + (("1".equals(pg) || pg == null || pg.isEmpty()) ? ".html" : "-" + pg + ".html");
        String html = get(url);
        if ((html == null || html.isEmpty()) && !"1".equals(pg)) {
            html = get(HOST + "/ddvodshow/" + tid + "--------" + pg + "---.html");
        }
        JSONObject result = new JSONObject();
        result.put("page", Integer.parseInt(pg == null || pg.isEmpty() ? "1" : pg));
        result.put("pagecount", 999);
        result.put("limit", 24);
        result.put("total", 999999);
        result.put("list", parseList(html));
        return result.toString();
    }

    @Override
    public String detailContent(List<String> ids) throws Exception {
        String vid = ids.get(0);
        String url = vid.startsWith("http") ? vid : HOST + "/ddvoddetail/" + vid + ".html";
        String html = get(url);

        String name = clean(match(html, P_TITLE_H1));
        if (name.isEmpty()) name = clean(match(html, P_TITLE_TAG));
        String pic = match(html, P_PIC);
        if (pic.isEmpty()) pic = match(html, P_PIC2);
        String desc = clean(match(html, P_DESC));
        if (desc.isEmpty()) desc = clean(match(html, P_DESC2));
        if (desc.isEmpty()) desc = clean(match(html, P_META_DESC));

        List<String> from = new ArrayList<>();
        List<String> groups = new ArrayList<>();

        List<String> blocks = new ArrayList<>();
        Matcher bm = P_BLOCK.matcher(html);
        while (bm.find()) blocks.add(bm.group(1));
        if (blocks.isEmpty()) {
            bm = P_BLOCK2.matcher(html);
            while (bm.find()) blocks.add(bm.group(1));
        }
        for (int i = 0; i < blocks.size(); i++) {
            String block = blocks.get(i);
            List<String> eps = new ArrayList<>();
            Set<String> lineSeen = new LinkedHashSet<>();
            Matcher em = P_EP.matcher(block);
            while (em.find()) {
                String u = fix(em.group(1));
                if (u.isEmpty() || lineSeen.contains(u)) continue; // 详情页会把同一集出现两次
                lineSeen.add(u);
                String t = clean(em.group(2));
                if (t.isEmpty()) t = "播放";
                eps.add(t + "$" + u);
            }
            if (eps.isEmpty()) continue;
            String line = clean(match(block, P_H3));
            if (line.isEmpty()) line = "线路" + (i + 1);
            from.add(line);
            groups.add(join(eps, "#"));
        }

        if (groups.isEmpty()) {
            List<String> eps = new ArrayList<>();
            Matcher em = Pattern.compile("<a[^>]+href=[\"']([^\"']*?/ddvodplay/" + Pattern.quote(vid) + "-[^\"']+)[\"'][^>]*>(.*?)</a>", Pattern.DOTALL).matcher(html);
            while (em.find()) {
                String u = fix(em.group(1));
                if (u.isEmpty()) continue;
                String t = clean(em.group(2));
                if (t.isEmpty()) t = "播放";
                eps.add(t + "$" + u);
            }
            if (!eps.isEmpty()) {
                from.add("线路W");
                groups.add(join(eps, "#"));
            }
        }
        if (groups.isEmpty()) {
            String u = fix(match(html, Pattern.compile("href=[\"']([^\"']*?/ddvodplay/" + Pattern.quote(vid) + "-1-1\\.html)[\"']")));
            if (!u.isEmpty()) {
                from.add("线路W");
                groups.add("播放$" + u);
            }
        }

        JSONObject vod = new JSONObject();
        vod.put("vod_id", vid);
        vod.put("vod_name", name);
        vod.put("vod_pic", fix(pic));
        vod.put("vod_remarks", clean(match(html, P_REMARKS)));
        vod.put("vod_year", clean(match(html, P_YEAR)));
        vod.put("vod_area", clean(match(html, P_AREA)));
        vod.put("vod_actor", clean(match(html, P_ACTOR)));
        vod.put("vod_director", clean(match(html, P_DIRECTOR)));
        vod.put("vod_content", desc);
        vod.put("vod_play_from", join(from, "$$$"));
        vod.put("vod_play_url", join(groups, "$$$"));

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
        String k = URLEncoder.encode(key, "UTF-8");
        String[] urls = {
                HOST + "/ddvodsearch/" + k + "-------------.html",
                HOST + "/ddvodsearch/-------------.html?wd=" + k,
                HOST + "/index.php/vod/search.html?wd=" + k,
                HOST + "/vodsearch/" + k + "-------------.html"
        };
        String html = "";
        for (String u : urls) {
            html = get(u);
            if (html != null && html.contains("ddvoddetail")) break;
        }
        JSONObject result = new JSONObject();
        result.put("list", parseList(html));
        result.put("page", Integer.parseInt(pg == null || pg.isEmpty() ? "1" : pg));
        return result.toString();
    }

    @Override
    public String playerContent(String flag, String id, List<String> vipFlags) throws Exception {
        JSONObject header = new JSONObject();
        header.put("User-Agent", UA);
        header.put("Referer", HOST + "/");
        header.put("Origin", HOST);

        JSONObject result = new JSONObject();
        String playUrl = "";
        String html = get(id);
        if (html != null && !html.isEmpty()) {
            String json = match(html, P_PLAYER);
            if (!json.isEmpty()) {
                try {
                    JSONObject player = new JSONObject(json);
                    playUrl = player.optString("url", "");
                    int encrypt = player.optInt("encrypt", 0);
                    if (encrypt == 1 && !playUrl.isEmpty()) {
                        // maccms 的 encrypt=1：url 做了两层编码
                        playUrl = URLDecoder.decode(URLDecoder.decode(playUrl, "UTF-8"), "UTF-8");
                    }
                } catch (Exception ignored) {
                }
            }
        }
        if (!playUrl.isEmpty() && playUrl.startsWith("http")) {
            result.put("parse", 0);
            result.put("url", playUrl);
            result.put("header", header);
            return result.toString();
        }

        // 兜底：交给宿主嗅探播放页
        result.put("parse", 1);
        result.put("url", id);
        result.put("header", header);
        return result.toString();
    }

    @Override
    public boolean isVideoFormat(String url) {
        if (url == null) return false;
        return url.matches("(?i).*\\.(m3u8|mp4|flv|avi|mkv|mov|ts)(\\?.*)?$");
    }

    @Override
    public boolean manualVideoCheck() {
        return false;
    }
}
