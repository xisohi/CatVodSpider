import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

import javax.net.ssl.*;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.List;

/** 本地验证 searchContent 兜底：/vod-map.html + 六个分类第一页 本地按片名过滤 */
public class NongMinFallbackDump {

    static void trustAll() throws Exception {
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(null, new TrustManager[]{new X509TrustManager() {
            public void checkClientTrusted(X509Certificate[] c, String a) {}
            public void checkServerTrusted(X509Certificate[] c, String a) {}
            public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
        }}, new java.security.SecureRandom());
        HttpsURLConnection.setDefaultSSLSocketFactory(ctx.getSocketFactory());
        HttpsURLConnection.setDefaultHostnameVerifier((h, s) -> true);
    }

    static String get(String url, String referer) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36");
        conn.setRequestProperty("Referer", referer);
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(20000);
        InputStream in = conn.getInputStream();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        in.close();
        return new String(bos.toByteArray(), "UTF-8");
    }

    public static void main(String[] args) throws Exception {
        trustAll();
        String host = "https://vip.wwgz.cn:5200";
        String[] keys = args.length > 0 ? args : new String[]{"云初", "特种兵", "飞驰"};

        long t0 = System.currentTimeMillis();
        Document mapDoc = Jsoup.parse(get(host + "/vod-map.html", host + "/"));
        String[] listUrls = {
                "/vod-list-id-1-pg-1.html", "/vod-list-id-2-pg-1.html", "/vod-list-id-12-pg-1.html",
                "/vod-list-id-3-pg-1.html", "/vod-list-id-4-pg-1.html", "/vod-list-id-26-pg-1.html"
        };
        List<Document> lists = new ArrayList<>();
        for (String u : listUrls) lists.add(Jsoup.parse(get(host + u, host + "/")));
        System.out.println("map + 6 分类首页 抓取耗时 " + (System.currentTimeMillis() - t0) + " ms");

        for (String key : keys) {
            List<String> hits = new ArrayList<>();
            for (Element li : mapDoc.select("div.map li")) {
                Element a = li.selectFirst("a");
                if (a == null) continue;
                String name = a.text().trim();
                String href = a.attr("href");
                if (name.isEmpty() || !href.contains("/vod-detail-id-")) continue;
                if (!name.toLowerCase().contains(key.toLowerCase())) continue;
                Element span = li.selectFirst("span");
                hits.add("[map] " + name + " | " + href + " | " + (span != null ? span.text().trim() : ""));
            }
            for (Document d : lists) {
                for (Element item : d.select(".globalPicList li")) {
                    Element a = item.selectFirst("a");
                    Element title = item.selectFirst(".sTit");
                    if (a == null || title == null) continue;
                    String href = a.attr("href");
                    if (!href.contains("/vod-detail-id-")) continue;
                    String name = title.text().trim();
                    if (!name.toLowerCase().contains(key.toLowerCase())) continue;
                    Element img = item.selectFirst("img");
                    String pic = img != null ? (img.attr("data-echo").isEmpty() ? img.attr("data-src") : img.attr("data-echo")) : "";
                    hits.add("[list] " + name + " | " + href + " | pic=" + (pic.length() > 40 ? pic.substring(0, 40) + "…" : pic));
                }
            }
            System.out.println("### 关键词 " + key + " → " + hits.size() + " 条");
            for (int i = 0; i < Math.min(hits.size(), 5); i++) System.out.println("   " + hits.get(i));
        }
    }
}
