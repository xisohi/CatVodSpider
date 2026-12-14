package com.github.catvod.spider;

import com.github.catvod.crawler.Spider;

import org.json.JSONArray;
import org.json.JSONObject;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

import java.net.URLEncoder;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSession;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

import okhttp3.ConnectionSpec;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * 可可影视（迁移自 E:\GitHub\XHYSosc\py\可可影视.py）
 * 纯 HTTP + HTML 解析，无 JS / 无本地代理；输出直接拼 JSON，
 * 不依赖宿主是否内置 bean.Vod / bean.Result / bean.Class。
 */
public class Keke extends Spider {

    private static final String SITE = "https://103.51.147.112:51120";
    private static final String RES_HOST = "https://vres.zyxpedu.com";
    private static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";
    private static final String MARK = "\u661F\u6CB3"; // 原脚本保留的站点标识

    private static final Pattern P_TITLE = Pattern.compile("<title>(.+?)</title>", Pattern.DOTALL);
    private static final Pattern P_OG_IMG = Pattern.compile("<meta\\s+property=\"og:image\"\\s+content=\"([^\"]+)\"");
    private static final Pattern P_DESC = Pattern.compile("<meta\\s+name=\"description\"\\s+content=\"([^\"]+)\"");
    private static final Pattern P_EP1 = Pattern.compile("<a[^>]+href=\"(/play/\\d+-(\\d+)-(\\d+)\\.html)\"[^>]+class=\"episode-item\"[^>]*>(.*?)</a>", Pattern.DOTALL);
    private static final Pattern P_EP2 = Pattern.compile("<a[^>]+class=\"episode-item\"[^>]+href=\"(/play/\\d+-(\\d+)-(\\d+)\\.html)\"[^>]*>(.*?)</a>", Pattern.DOTALL);
    private static final Pattern P_LABEL = Pattern.compile("class=\"source-item-label\"[^>]*>([^<]+)<");
    private static final Pattern P_TOKEN = Pattern.compile("name=\"t\" value=\"([^\"]+)\"");
    private static final Pattern P_SRC1 = Pattern.compile("src:\\s*[\"']([^\"']+\\.(?:m3u8|mp4)[^\"']*)[\"']");
    private static final Pattern P_SRC2 = Pattern.compile("\"url\"\\s*:\\s*\"([^\"]+\\.(?:m3u8|mp4)[^\"]*)\"");
    private static final Pattern P_SRC3 = Pattern.compile("url\\s*:\\s*'([^']+\\.(?:m3u8|mp4)[^']*)'");
    private static final Pattern P_ANY = Pattern.compile("https?://[^\\s\"'<>]+\\.(?:m3u8|mp4)[^\\s\"'<>]*");

    private OkHttpClient client;

    private synchronized OkHttpClient http() {
        if (client != null) return client;
        try {
            TrustManager[] trustAll = new TrustManager[]{new X509TrustManager() {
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
            context.init(null, trustAll, new SecureRandom());
            client = new OkHttpClient.Builder()
                    .connectTimeout(15, TimeUnit.SECONDS)
                    .readTimeout(20, TimeUnit.SECONDS)
                    .sslSocketFactory(context.getSocketFactory(), (X509TrustManager) trustAll[0])
                    .hostnameVerifier(new HostnameVerifier() {
                        @Override
                        public boolean verify(String hostname, SSLSession session) {
                            return true;
                        }
                    })
                    .connectionSpecs(Arrays.asList(ConnectionSpec.MODERN_TLS, ConnectionSpec.COMPATIBLE_TLS))
                    .build();
        } catch (Exception e) {
            client = new OkHttpClient.Builder()
                    .connectTimeout(15, TimeUnit.SECONDS)
                    .readTimeout(20, TimeUnit.SECONDS)
                    .build();
        }
        return client;
    }

    private Map<String, String> headers() {
        Map<String, String> map = new HashMap<>();
        map.put("User-Agent", UA);
        map.put("Referer", SITE + "/");
        map.put("Accept-Language", "zh-CN,zh;q=0.9");
        return map;
    }

    private String get(String url) {
        try {
            Request.Builder builder = new Request.Builder().url(url);
            for (Map.Entry<String, String> entry : headers().entrySet()) builder.header(entry.getKey(), entry.getValue());
            Response response = http().newCall(builder.build()).execute();
            try {
                return response.body() == null ? "" : response.body().string();
            } finally {
                response.close();
            }
        } catch (Exception e) {
            return "";
        }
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
        if (pic == null) return "";
        if (pic.startsWith("/")) return RES_HOST + pic;
        return pic;
    }

    @Override
    public void init(android.content.Context context) {
    }

    @Override
    public String homeContent(boolean filter) throws Exception {
        JSONArray classes = new JSONArray();
        classes.put(item("1", "电影"));
        classes.put(item("2", "连续剧"));
        classes.put(item("3", "动漫"));
        classes.put(item("4", "综艺纪录"));
        classes.put(item("6", "短剧"));

        Document doc = Jsoup.parse(get(SITE + "/channel/1.html"));
        JSONArray list = parseList(doc.select(".module-item"));
        JSONArray cut = new JSONArray();
        for (int i = 0; i < list.length() && i < 24; i++) cut.put(list.getJSONObject(i));

        JSONObject result = new JSONObject();
        result.put("class", classes);
        result.put("list", cut);
        return result.toString();
    }

    private JSONObject item(String id, String name) throws Exception {
        JSONObject object = new JSONObject();
        object.put("type_id", id);
        object.put("type_name", name);
        return object;
    }

    private JSONArray parseList(Elements items) throws Exception {
        JSONArray list = new JSONArray();
        if (items == null) return list;
        for (Element item : items) {
            Element a = item.selectFirst("a.v-item");
            String href = a == null ? "" : a.attr("href");
            String vid = getVid(href);
            if (vid.isEmpty()) continue;

            String title = "";
            for (Element t : item.select(".v-item-title")) {
                String text = t.text().trim();
                if (!text.isEmpty() && !text.equals("可可影视-kekys.com")) {
                    title = text;
                    break;
                }
            }
            if (title.isEmpty()) continue;

            String pic = "";
            for (Element img : item.select("img")) {
                String src = img.attr("data-original");
                if (src.isEmpty()) src = img.attr("src");
                if (!src.isEmpty() && !src.contains("placeholder") && !src.contains("logo_placeholder")) {
                    pic = fixPic(src);
                    break;
                }
            }

            String note = "";
            Element bottom = item.selectFirst(".v-item-bottom span");
            if (bottom != null) note = bottom.text().trim();

            JSONObject vod = new JSONObject();
            vod.put("vod_id", vid);
            vod.put("vod_name", title);
            vod.put("vod_pic", pic);
            vod.put("vod_remarks", note);
            list.put(vod);
        }
        return list;
    }

    @Override
    public String categoryContent(String tid, String pg, boolean filter, HashMap<String, String> extend) throws Exception {
        int page = 1;
        try {
            page = Integer.parseInt(pg);
        } catch (Exception ignored) {
        }
        Document doc = Jsoup.parse(get(SITE + "/channel/" + tid + ".html?page=" + page));
        JSONArray list = parseList(doc.select(".module-item"));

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
        Matcher m = P_TITLE.matcher(html);
        if (m.find()) {
            name = m.group(1);
            int idx = name.indexOf('-');
            if (idx > 0) name = name.substring(0, idx);
            name = name.trim();
        }

        String pic = "";
        m = P_OG_IMG.matcher(html);
        if (m.find()) pic = fixPic(m.group(1));
        if (pic.isEmpty()) {
            Element poster = Jsoup.parse(html).selectFirst("img[data-original]");
            if (poster != null) pic = fixPic(poster.attr("data-original"));
            if (pic.isEmpty() && poster != null) pic = fixPic(poster.attr("src"));
        }

        String desc = "";
        m = P_DESC.matcher(html);
        if (m.find()) desc = m.group(1).trim();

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
                String text = Jsoup.parse(ep.group(4)).text().trim();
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
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < entry.getValue().size(); i++) {
                if (i > 0) sb.append("#");
                sb.append(entry.getValue().get(i));
            }
            url.add(sb.toString());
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

    private String join(List<String> list, String sep) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(sep);
            sb.append(list.get(i));
        }
        return sb.toString();
    }

    private String firstGroup(Pattern pattern, String text) {
        Matcher matcher = pattern.matcher(text);
        return matcher.find() ? matcher.group(1) : "";
    }

    @Override
    public String playerContent(String flag, String id, List<String> vipFlags) throws Exception {
        String playUrl = id.startsWith("http") ? id : SITE + id;
        String html = get(playUrl);
        String videoUrl = "";
        if (!html.isEmpty()) {
            videoUrl = firstGroup(P_SRC1, html);
            if (videoUrl.isEmpty()) videoUrl = firstGroup(P_SRC2, html);
            if (videoUrl.isEmpty()) videoUrl = firstGroup(P_SRC3, html);
            if (videoUrl.isEmpty()) {
                Matcher any = P_ANY.matcher(html);
                if (any.find()) videoUrl = any.group();
            }
        }

        JSONObject header = new JSONObject();
        header.put("User-Agent", UA);
        header.put("Referer", SITE + "/");

        JSONObject result = new JSONObject();
        if (!videoUrl.isEmpty()) {
            result.put("parse", 0);
            result.put("url", videoUrl);
            result.put("header", header);
        } else {
            result.put("parse", 1);
            result.put("url", playUrl);
            result.put("header", header);
        }
        result.put("jx", 0);
        return result.toString();
    }

    @Override
    public String searchContent(String key, boolean quick) throws Exception {
        String keyword = URLEncoder.encode(key, "UTF-8").replace("+", "%20");
        String html = get(SITE + "/search?k=" + keyword);
        Matcher tm = P_TOKEN.matcher(html);
        if (tm.find()) {
            String token = tm.group(1);
            html = get(SITE + "/search?k=" + keyword + "&t=" + URLEncoder.encode(token, "UTF-8"));
        }

        JSONArray list = new JSONArray();
        Document doc = Jsoup.parse(html);
        for (Element item : doc.select(".search-result-item")) {
            String href = item.attr("href");
            String vid = getVid(href);
            if (vid.isEmpty()) continue;

            String title = "";
            Element titleEl = item.selectFirst(".title");
            if (titleEl != null) title = titleEl.text().trim();
            if (title.isEmpty()) {
                Element img = item.selectFirst("img");
                if (img != null) title = img.attr("alt").trim();
                if (title.isEmpty() && img != null) title = img.attr("title").trim();
            }

            String pic = "";
            for (Element img : item.select("img")) {
                String src = img.attr("data-original");
                if (src.isEmpty()) src = img.attr("src");
                if (!src.isEmpty() && !src.contains("placeholder") && !src.contains("logo_placeholder")) {
                    pic = fixPic(src);
                    break;
                }
            }

            if (title.isEmpty()) continue;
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
