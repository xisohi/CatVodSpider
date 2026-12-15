import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

import javax.net.ssl.*;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.List;

/**
 * 本地用 JVM 复现 NongMin.detailContent 的选择器行为，打印 play_from / play_url 结构
 */
public class NongMinDetailDump {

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
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        in.close();
        return new String(bos.toByteArray(), "UTF-8");
    }

    public static void main(String[] args) throws Exception {
        trustAll();
        String host = "https://vip.wwgz.cn:5200";
        String url = args.length > 0 ? args[0] : host + "/vod-detail-id-133103.html";
        String html = get(url, host + "/");
        Document doc = Jsoup.parse(html);

        Element tabBox = doc.selectFirst("#leftTabBox");
        if (tabBox == null) {
            System.out.println("no tabBox");
            return;
        }
        List<String> playFrom = new ArrayList<>();
        for (Element tab : tabBox.select("ul li")) playFrom.add(tab.text());
        System.out.println("tabs(ul li) count = " + playFrom.size());
        for (int i = 0; i < playFrom.size(); i++) System.out.println("  [" + i + "] " + playFrom.get(i));

        Elements numLists = tabBox.select(".numList");
        System.out.println("numList count = " + numLists.size());
        for (Element nl : numLists) {
            Elements liItems = nl.select("li");
            System.out.println("  numList id=" + nl.id() + " li=" + liItems.size() + " firstA=" +
                    (liItems.size() > 0 && liItems.first().selectFirst("a") != null ? liItems.first().selectFirst("a").text() : "-"));
        }

        // 模拟 play_url
        List<String> playUrls = new ArrayList<>();
        for (Element numList : numLists) {
            Elements liItems = numList.select("li");
            List<String> eps = new ArrayList<>();
            for (int i = liItems.size() - 1; i >= 0; i--) {
                Element a = liItems.get(i).selectFirst("a");
                if (a != null) eps.add(a.text().trim() + "$" + host + a.attr("href") + "##" + a.text().trim());
            }
            playUrls.add(String.join("#", eps));
        }
        System.out.println("==== play_from joined ====");
        System.out.println(String.join("$$$", playFrom));
        System.out.println("==== play_url[0] first 200 ====");
        System.out.println(playUrls.isEmpty() ? "-" : playUrls.get(0).substring(0, Math.min(200, playUrls.get(0).length())));
    }
}
