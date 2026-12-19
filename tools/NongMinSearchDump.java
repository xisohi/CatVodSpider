import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

import javax.net.ssl.*;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.security.cert.X509Certificate;

/** 本地复现 NongMin.searchContent 的 POST 搜索与解析，判断代码层是否可用 */
public class NongMinSearchDump {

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

    static String post(String url, String form, String referer) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36");
        conn.setRequestProperty("Referer", referer);
        conn.setRequestProperty("Accept", "text/html");
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(20000);
        OutputStream os = conn.getOutputStream();
        os.write(form.getBytes("UTF-8"));
        os.close();
        int code = conn.getResponseCode();
        InputStream in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        in.close();
        System.out.println("HTTP " + code);
        return new String(bos.toByteArray(), "UTF-8");
    }

    public static void main(String[] args) throws Exception {
        trustAll();
        String host = "https://vip.wwgz.cn:5200";
        String key = args.length > 0 ? args[0] : "云初令";
        String html = post(host + "/index.php?m=vod-search", "wd=" + URLEncoder.encode(key, "UTF-8"), host + "/");
        System.out.println("page len = " + html.length());

        Document doc = Jsoup.parse(html);
        Elements items = doc.select("#data_list li");
        System.out.println("items = " + items.size());
        for (Element item : items) {
            Element aTag = item.selectFirst("a");
            Element img = item.selectFirst(".lazyload");
            Element title = item.selectFirst(".sTit");
            Elements des = item.select(".sDes");
            String remark = des.size() > 0 ? des.last().text() : "";
            System.out.println("  name=" + (title != null ? title.text() : "-")
                    + " | id=" + (aTag != null ? aTag.attr("href") : "-")
                    + " | pic=" + (img != null ? img.attr("data-src") : "-")
                    + " | remark=" + remark);
        }
    }
}
