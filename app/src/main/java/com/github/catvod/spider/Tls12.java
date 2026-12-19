package com.github.catvod.spider;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.Socket;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.X509TrustManager;

/**
 * Android 4.4(API19) 的 HTTPS 兼容工具（spider 通用，可直接引用）。
 *
 * <h3>为什么需要它</h3>
 * 4.4 的 Conscrypt 默认只启用 TLSv1，而现在绝大多数服务端已经禁用 TLSv1，
 * 不显式打开 TLSv1.2 就会握手失败，表现通常是：
 * <pre>
 *   javax.net.ssl.SSLHandshakeException / SSLException: Connection closed by peer
 *   java.net.SocketException: Connection reset
 *   EOFException
 * </pre>
 * 这种失败非常容易被误判成"接口改了"或"被墙了"，排查成本很高。
 *
 * <h3>为什么放在 spider 包</h3>
 * jar/genJar.bat 只把 com.github.catvod.spider、parser、js 三个包打进 custom_spider.jar，
 * 工程里 net/SSLCompat（OkHttp 链路在用）不会进包，spider 内无法引用，
 * 所以这里自带一份自包含实现，不依赖宿主，也不依赖 okhttp。
 *
 * <h3>用法</h3>
 * <pre>
 * HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
 * Tls12.apply(conn);          // 仅对 HTTPS 生效，HTTP 自动忽略
 * </pre>
 * 也可以单独取工厂：
 * <pre>
 * conn.setSSLSocketFactory(Tls12.factory());
 * </pre>
 */
public class Tls12 {

    /** 优先启用的协议，按服务端支持情况依次开启 */
    private static final String[] PREFERRED_PROTOCOLS = {"TLSv1.2", "TLSv1.1", "TLSv1"};

    /**
     * 4.4 的默认 cipher 列表偏旧，部分服务端只接受 ECDHE-GCM。
     * 这里在系统默认基础上做"补齐"，不裁剪，避免影响原本能连的站点。
     */
    private static final String[] EXTRA_CIPHERS = {
            "TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256",
            "TLS_ECDHE_RSA_WITH_AES_256_GCM_SHA384",
            "TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256",
            "TLS_ECDHE_ECDSA_WITH_AES_256_GCM_SHA384",
            "TLS_ECDHE_RSA_WITH_AES_128_CBC_SHA256",
            "TLS_ECDHE_ECDSA_WITH_AES_128_CBC_SHA256",
            "TLS_RSA_WITH_AES_128_GCM_SHA256",
            "TLS_RSA_WITH_AES_256_GCM_SHA384"
    };

    private static volatile SSLSocketFactory sFactory;

    private Tls12() {
    }

    /** 给连接挂上兼容 4.4 的 TLS 配置；HTTP 连接直接忽略（不会抛异常） */
    public static void apply(HttpURLConnection conn) {
        if (conn == null || !(conn instanceof HttpsURLConnection)) return;
        HttpsURLConnection https = (HttpsURLConnection) conn;
        https.setSSLSocketFactory(factory());
        // 信任所有证书：爬虫场景常见自签/域名不匹配，行为与其他源保持一致
        https.setHostnameVerifier(ALL_HOST);
    }

    /** 兼容 4.4 的 SSLSocketFactory，可单独用于 okhttp / 其他 http 客户端 */
    public static SSLSocketFactory factory() {
        if (sFactory == null) {
            synchronized (Tls12.class) {
                if (sFactory == null) sFactory = build();
            }
        }
        return sFactory;
    }

    private static SSLSocketFactory build() {
        try {
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(null, new X509TrustManager[]{TM}, new SecureRandom());
            return new Impl(ctx.getSocketFactory());
        } catch (Throwable t) {
            // 极端情况下退回系统默认，至少不会让整个源崩掉
            return (SSLSocketFactory) SSLSocketFactory.getDefault();
        }
    }

    /** 取运行时真正支持的协议/套件，避免在低版本上 set 了不支持的值而抛异常 */
    private static final class Impl extends SSLSocketFactory {

        private final SSLSocketFactory base;
        private final String[] protocols;
        private final String[] ciphers;

        Impl(SSLSocketFactory base) {
            this.base = base;
            SSLSocket probe = null;
            String[] p = null;
            String[] c = null;
            try {
                probe = (SSLSocket) base.createSocket();
                p = pickProtocols(probe);
                c = pickCiphers(probe);
            } catch (Throwable ignored) {
            } finally {
                closeQuietly(probe);
            }
            this.protocols = p;
            this.ciphers = c;
        }

        private static String[] pickProtocols(SSLSocket probe) {
            List<String> supported = Arrays.asList(probe.getSupportedProtocols());
            List<String> out = new ArrayList<String>();
            for (String name : PREFERRED_PROTOCOLS) {
                if (supported.contains(name)) out.add(name);
            }
            return out.isEmpty() ? null : out.toArray(new String[0]);
        }

        private static String[] pickCiphers(SSLSocket probe) {
            List<String> enabled = Arrays.asList(probe.getEnabledCipherSuites());
            List<String> supported = Arrays.asList(probe.getSupportedCipherSuites());
            // 保留系统默认，再补上缺失的现代套件
            LinkedHashSet<String> out = new LinkedHashSet<String>(enabled);
            for (String name : EXTRA_CIPHERS) {
                if (supported.contains(name)) out.add(name);
            }
            return out.toArray(new String[0]);
        }

        private static void closeQuietly(Socket s) {
            if (s == null) return;
            try {
                s.close();
            } catch (Throwable ignored) {
            }
        }

        private Socket patch(Socket s) {
            if (s instanceof SSLSocket) {
                SSLSocket ssl = (SSLSocket) s;
                try {
                    if (protocols != null) ssl.setEnabledProtocols(protocols);
                    if (ciphers != null) ssl.setEnabledCipherSuites(ciphers);
                } catch (Throwable ignored) {
                }
            }
            return s;
        }

        @Override
        public String[] getDefaultCipherSuites() {
            return ciphers != null ? ciphers : base.getDefaultCipherSuites();
        }

        @Override
        public String[] getSupportedCipherSuites() {
            return base.getSupportedCipherSuites();
        }

        @Override
        public Socket createSocket(Socket s, String host, int port, boolean autoClose) throws IOException {
            return patch(base.createSocket(s, host, port, autoClose));
        }

        @Override
        public Socket createSocket(String host, int port) throws IOException {
            return patch(base.createSocket(host, port));
        }

        @Override
        public Socket createSocket(String host, int port, InetAddress localHost, int localPort) throws IOException {
            return patch(base.createSocket(host, port, localHost, localPort));
        }

        @Override
        public Socket createSocket(InetAddress host, int port) throws IOException {
            return patch(base.createSocket(host, port));
        }

        @Override
        public Socket createSocket(InetAddress address, int port, InetAddress localAddress, int localPort) throws IOException {
            return patch(base.createSocket(address, port, localAddress, localPort));
        }
    }

    private static final javax.net.ssl.HostnameVerifier ALL_HOST = new javax.net.ssl.HostnameVerifier() {
        @Override
        public boolean verify(String hostname, SSLSession session) {
            return true;
        }
    };

    private static final X509TrustManager TM = new X509TrustManager() {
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
    };
}
