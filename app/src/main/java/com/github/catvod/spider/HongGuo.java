package com.github.catvod.spider;

import android.content.Context;

import com.github.catvod.crawler.Spider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.Charset;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPOutputStream;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * 短剧·正经·红果短剧 (hongguoduanju.com / fqnovel API) ported to pure JDK.
 * Signature layer: HgSign (V3 + branch0), HgV5 (V5 playback), HgCenc (CENC/MP4).
 */
public class HongGuo extends Spider {

    static final String HOST = "https://api5-normal-sinfonlinea.fqnovel.com";
    static final String REGISTER_HOST = "https://log5-applog-lf.fqnovel.com";
    static final String APP_VERSION_CODE = "73532";
    static final String APP_VERSION_NAME = "7.3.5.32";
    static final String SEARCH_VER = "74332";
    static final String SEARCH_VN = "7.4.3.32";
    static final String UA = "com.phoenix.read/73532 (Linux; U; Android 16; zh_CN; 25053RT47C; "
            + "Build/BP2A.250605.031.A3; Cronet/TTNetVersion:04657795 2026-01-23 QuicVersion:c67e9834 2025-09-08)";
    static final String MEDIA_UA = "com.phoenix.read/74332";
    static final String EP = "mc-episode-v1:";
    static final String PROXY_TYPE = "mc_cenc";

    static final Charset UTF8 = Charset.forName("UTF-8");
    private static final Random RND = new Random();
    private static final Pattern VIDEO_ID = Pattern.compile("\\d{1,30}");
    private static final Pattern TAG = Pattern.compile("<[^>]*>");
    private static final Pattern SPACES = Pattern.compile("\\s+");
    private static final Pattern DIGITS = Pattern.compile("\\d+");
    private static final Pattern QUALITY = Pattern.compile("(2160|1440|1080|720|576|540|480|360)");
    private static final Pattern RANGE_SPEC = Pattern.compile("bytes=(\\d*)-(\\d*)");
    private static final Pattern RANGE_TOTAL = Pattern.compile("bytes\\s+0-\\d+/(\\d+)");

    static final String[][] CATEGORIES = {
            {"short", "🎬真人短剧", "short_play", "default"},
            {"comic", "🎨漫剧", "comic_series", "comic_series"},
            {"ai", "🤖AI剧", "ai_series", "ai_series"},
    };

    /**
     * 是否在 homeContent 下发筛选面板。
     * 某些宿主（XHYSTV/4.4 盒子）在 homeContent 带 filters 时会整段丢弃首页数据，
     * 表现为顶部只剩"主页"、内容区还是历史；置 false 时先保证分类与首页列表正常。
     */
    static final boolean SHOW_FILTERS = false;

    static final String[] FILTER_KEYS = {"category_dim_theme", "category_dim_role", "category_dim_epoch",
            "category_dim_art_style", "sort", "gender", "online_time", "update_status", "creation_status"};

    static final String[] FILTER_ORDER = {"gender", "category_dim_theme", "category_dim_role", "category_dim_epoch",
            "category_dim_art_style", "update_status", "creation_status", "sort", "online_time"};

    static final Map<String, String> FILTER_NAMES = new HashMap<>();

    static {
        FILTER_NAMES.put("category_dim_theme", "题材");
        FILTER_NAMES.put("category_dim_role", "角色");
        FILTER_NAMES.put("category_dim_epoch", "年代");
        FILTER_NAMES.put("category_dim_art_style", "画风");
        FILTER_NAMES.put("sort", "排序");
        FILTER_NAMES.put("gender", "分区");
        FILTER_NAMES.put("online_time", "上新时间");
        FILTER_NAMES.put("update_status", "更新状态");
        FILTER_NAMES.put("creation_status", "创作状态");
    }

    private static OkHttpClient hgClient;
    private static OkHttpClient looseClient;
    /** Hosts whose certificate chain the device trust store rejects (Android 4.4). */
    private static final java.util.Set<String> LOOSE_HOSTS =
            java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<String, Boolean>());
    private static ExecutorService pool;

    private File cacheDir;
    /** Diagnostic log directory (files/hongguo); null before init(). */
    private static File logDir;
    private String deviceId;
    private String installId;
    private String cdid;
    private boolean registered;

    private final Map<String, Object> pageCache = new LinkedHashMap<String, Object>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Object> eldest) {
            return size() > 96;
        }
    };
    private final Map<String, JSONObject> pageState = new LinkedHashMap<>();
    private final Map<String, JSONObject> panelCache = new HashMap<>();
    private final Map<String, JSONObject> detailCache = new LinkedHashMap<String, JSONObject>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, JSONObject> eldest) {
            return size() > 24;
        }
    };
    private final Map<String, JSONObject> modelCache = new LinkedHashMap<String, JSONObject>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, JSONObject> eldest) {
            return size() > 20;
        }
    };
    private final Map<String, Object> searchCache = new LinkedHashMap<String, Object>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Object> eldest) {
            return size() > 48;
        }
    };
    private final Map<String, JSONObject> searchState = new LinkedHashMap<>();

    // ==================== lifecycle ====================

    @Override
    public void init(Context context, String extend) throws Exception {
        if (context != null) {
            cacheDir = new File(context.getFilesDir(), "hongguo");
            if (!cacheDir.exists()) {
                cacheDir.mkdirs();
            }
            logDir = cacheDir;
        }
        loadIdentity();
    }

    /** Display name used by the host when it asks for a label. */
    public String getName() {
        return "短剧·正经·红果短剧";
    }

    @Override
    public boolean isVideoFormat(String url) {
        return url != null && url.contains("/proxy");
    }

    @Override
    public boolean manualVideoCheck() {
        return false;
    }

    @Override
    public void destroy() {
        pageCache.clear();
        pageState.clear();
        panelCache.clear();
        detailCache.clear();
        modelCache.clear();
        searchCache.clear();
        searchState.clear();
    }

    private static synchronized OkHttpClient hgClient() {
        if (hgClient == null) {
            hgClient = new OkHttpClient.Builder()
                    .connectTimeout(15, TimeUnit.SECONDS)
                    .readTimeout(40, TimeUnit.SECONDS)
                    .writeTimeout(30, TimeUnit.SECONDS)
                    .retryOnConnectionFailure(true)
                    .build();
        }
        return hgClient;
    }

    private static synchronized ExecutorService pool() {
        if (pool == null) {
            pool = Executors.newFixedThreadPool(4);
        }
        return pool;
    }

    // ==================== helpers ====================

    /** Appends one diagnostic line (plus a short stack) to files/hongguo/debug.log. */
    static void dbg(String tag, Throwable e) {
        if (logDir == null) {
            return;
        }
        StringBuilder sb = new StringBuilder(320);
        sb.append(new java.text.SimpleDateFormat("MM-dd HH:mm:ss", Locale.ROOT)
                .format(new java.util.Date()));
        sb.append(' ').append(tag);
        if (e != null) {
            sb.append(" -> ").append(e.getClass().getName());
            if (e.getMessage() != null) {
                String msg = e.getMessage();
                sb.append(": ").append(msg.length() > 300 ? msg.substring(0, 300) : msg);
            }
            sb.append('\n');
            StackTraceElement[] st = e.getStackTrace();
            for (int i = 0; i < st.length && i < 6; i++) {
                sb.append("    at ").append(st[i]).append('\n');
            }
        }
        sb.append('\n');
        appendLog(sb.toString());
    }

    /** debug.log rotation: keep the newest ~128KB so a stuck device cannot fill storage. */
    private static synchronized void appendLog(String text) {
        try {
            if (logDir == null) {
                return;
            }
            File f = new File(logDir, "debug.log");
            if (f.length() > 128 * 1024) {
                f.delete();
            }
            FileOutputStream out = new FileOutputStream(f, true);
            try {
                out.write(text.getBytes(UTF8));
            } finally {
                out.close();
            }
        } catch (Throwable ignored) {
            // logging must never break playback
        }
    }

    static String str(JSONObject o, String key) {
        if (o == null || !o.has(key) || o.isNull(key)) {
            return "";
        }
        return String.valueOf(o.opt(key));
    }

    static String first(String... values) {
        for (String v : values) {
            if (v != null && v.length() > 0) {
                return v;
            }
        }
        return "";
    }

    static int toInt(String value) {
        if (value == null) {
            return 0;
        }
        Matcher m = DIGITS.matcher(value);
        if (!m.find()) {
            return 0;
        }
        try {
            return Integer.parseInt(m.group());
        } catch (Exception e) {
            return 0;
        }
    }

    static String clean(String value) {
        if (value == null) {
            return "";
        }
        String s = TAG.matcher(value).replaceAll("");
        s = s.replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&");
        return SPACES.matcher(s).replaceAll(" ").trim();
    }

    static String cover(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.trim();
        if (s.startsWith("//")) {
            s = "https:" + s;
        }
        int scheme = s.indexOf("://");
        if (scheme <= 0) {
            return "";
        }
        String rest = s.substring(scheme + 3);
        int slash = rest.indexOf('/');
        String host = (slash < 0 ? rest : rest.substring(0, slash)).toLowerCase(Locale.ROOT);
        String path = slash < 0 ? "" : rest.substring(slash);
        boolean known = host.endsWith(".fqnovelpic.com") || host.endsWith(".byteimg.com");
        int tilde = path.indexOf('~');
        if (known && path.startsWith("/novel-pic/") && tilde > 0) {
            return "https://p3-novel.byteimg.com" + path.substring(0, tilde) + "~tplv-shrink:640:0.image";
        }
        String schemeName = s.substring(0, scheme).toLowerCase(Locale.ROOT);
        if (!"https".equals(schemeName) && !"http".equals(schemeName)) {
            return "";
        }
        return s;
    }

    static String qualityName(String value) {
        if (value == null) {
            return "idx";
        }
        Matcher m = QUALITY.matcher(value.toLowerCase(Locale.ROOT));
        return m.find() ? m.group(1) : "idx";
    }

    static boolean validId(String value) {
        return value != null && VIDEO_ID.matcher(value).matches();
    }

    private static JSONObject parse(String text) throws Exception {
        return new JSONObject(text);
    }

    private static JSONObject obj(JSONObject o, String key) {
        if (o == null) {
            return null;
        }
        return o.optJSONObject(key);
    }

    private static JSONArray arr(JSONObject o, String key) {
        if (o == null) {
            return null;
        }
        return o.optJSONArray(key);
    }

    static String b64(byte[] data) {
        return HgSign.b64(data);
    }

    static byte[] unb64(String value) {
        return HgSign.unb64(value);
    }

    private static byte[] gzip(byte[] data) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        GZIPOutputStream gz = new GZIPOutputStream(out);
        gz.write(data);
        gz.finish();
        gz.close();
        return out.toByteArray();
    }

    private static byte[] aesCbc(byte[] key, byte[] iv, byte[] data, boolean encrypt) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/CBC/NoPadding");
        cipher.init(encrypt ? Cipher.ENCRYPT_MODE : Cipher.DECRYPT_MODE,
                new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
        return cipher.doFinal(data);
    }

    private static String join(List<String> parts, String sep) {
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (sb.length() > 0) {
                sb.append(sep);
            }
            sb.append(p);
        }
        return sb.toString();
    }

    private static String joinArray(JSONArray array, String sep) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < array.length(); i++) {
            if (sb.length() > 0) {
                sb.append(sep);
            }
            sb.append(array.optString(i));
        }
        return sb.toString();
    }

    // ==================== identity ====================

    private File identityFile() {
        return cacheDir == null ? null : new File(cacheDir, "anonymous-install.json");
    }

    private void loadIdentity() {
        File file = identityFile();
        if (file == null || !file.exists()) {
            return;
        }
        try {
            JSONObject d = parse(new String(readFile(file), UTF8));
            long time = d.optLong("time", 0);
            if (System.currentTimeMillis() / 1000L - time > 7L * 86400L) {
                return;
            }
            String dev = str(d, "device_id");
            String iid = str(d, "install_id");
            if (!validId(dev) || !validId(iid)) {
                return;
            }
            deviceId = dev;
            installId = iid;
            cdid = str(d, "cdid");
            registered = true;
        } catch (Exception ignored) {
        }
    }

    private static byte[] readFile(File file) throws Exception {
        FileInputStream in = new FileInputStream(file);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } finally {
            in.close();
        }
    }

    private static void writeFile(File file, byte[] data) throws Exception {
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        FileOutputStream out = new FileOutputStream(file);
        try {
            out.write(data);
            out.flush();
        } finally {
            out.close();
        }
    }

    private synchronized void ensureDevice() throws Exception {
        if (registered && deviceId != null && installId != null) {
            return;
        }
        if (cdid == null || cdid.length() == 0) {
            cdid = java.util.UUID.randomUUID().toString();
        }
        JSONObject value = registerDevice();
        deviceId = value.getString("device_id");
        installId = value.getString("install_id");
        registered = true;
        try {
            File file = identityFile();
            if (file != null) {
                value.put("time", System.currentTimeMillis() / 1000L);
                writeFile(file, value.toString().getBytes(UTF8));
            }
        } catch (Exception ignored) {
        }
    }

    /** Invalidates the cached anonymous identity (py _refresh_device). */
    private void forgetDevice() {
        registered = false;
        deviceId = null;
        installId = null;
        File file = identityFile();
        if (file != null && file.exists()) {
            file.delete();
        }
    }

    private JSONObject registerDevice() throws Exception {
        long now = System.currentTimeMillis();
        String localCdid = cdid != null ? cdid : java.util.UUID.randomUUID().toString();
        byte[] openudid = new byte[8];
        RND.nextBytes(openudid);

        JSONObject header = new JSONObject();
        header.put("display_name", "红果免费短剧");
        header.put("update_version_code", 73932);
        header.put("manifest_version_code", 73932);
        header.put("app_version_minor", "7.3.9.32");
        header.put("aid", 8662);
        header.put("channel", "update_64");
        header.put("package", "com.phoenix.read");
        header.put("app_version", "7.3.9.32");
        header.put("version_code", 73932);
        header.put("sdk_version", "3.7.0-rc.34-fanqie-xiaoshuo");
        header.put("sdk_target_version", 29);
        header.put("git_hash", "3a88f4e");
        header.put("os", "Android");
        header.put("os_version", "16");
        header.put("os_api", 36);
        header.put("device_model", "25053RT47C");
        header.put("device_brand", "Redmi");
        header.put("device_manufacturer", "Redmi");
        header.put("cpu_abi", "arm64-v8a");
        header.put("release_build", "b5e187f");
        header.put("density_dpi", 520);
        header.put("display_density", "mdpi");
        header.put("resolution", "1280x2772");
        header.put("language", "zh");
        header.put("timezone", 8);
        header.put("access", "wifi");
        header.put("not_request_sender", 0);
        header.put("carrier", "CHINA MOBILE");
        header.put("mcc_mnc", "46000");
        header.put("rom", "eng.root.20231116.160340");
        header.put("rom_version", "W528JS release-keys");
        header.put("cdid", localCdid);
        header.put("sig_hash", "56a962410c494bbaf0b58dba20cae56f");
        header.put("openudid", HgSign.hex(openudid).toLowerCase(Locale.ROOT));
        header.put("clientudid", java.util.UUID.randomUUID().toString());
        header.put("ipv6_list", new JSONArray());
        header.put("region", "CN");
        header.put("tz_name", "Asia/Shanghai");
        header.put("tz_offset", 28800);
        header.put("sim_region", "cn");
        header.put("sim_serial_number", new JSONArray());
        header.put("oaid_may_support", false);
        header.put("req_id", java.util.UUID.randomUUID().toString());
        header.put("device_platform", "android");
        JSONObject custom = new JSONObject();
        custom.put("account_region_src", "fallback");
        custom.put("account_region", "cn");
        custom.put("host_bit", 64);
        custom.put("dragon_device_type", "phone");
        header.put("custom", custom);
        header.put("pre_installed_channel", "");
        header.put("apk_first_install_time", now);
        header.put("is_system_app", 0);
        header.put("sdk_flavor", "china");
        header.put("guest_mode", 0);

        JSONObject payload = new JSONObject();
        payload.put("magic_tag", "ss_app_log");
        payload.put("header", header);
        payload.put("_gen_time", now);

        byte[] compressed = gzip(payload.toString().getBytes(UTF8));
        byte[] seed = new byte[32];
        RND.nextBytes(seed);
        byte[] salt = HgSign.str2bytes("4dd4c2e6b83162090e52b3c7a6733ba41cb2462b829ab58a196b39db57177524"
                + "f49baf7f08e8d68d26a72e37c1a95a2f1f05a51892aef2949732b62a38aadd58");
        byte[] derived = HgSign.sha512(HgSign.concat(HgSign.sha512(seed), salt));
        byte[] raw = HgSign.concat(HgSign.sha512(compressed), compressed);
        int pad = 16 - raw.length % 16;
        byte[] padded = new byte[raw.length + pad];
        System.arraycopy(raw, 0, padded, 0, raw.length);
        for (int i = 0; i < pad; i++) {
            padded[raw.length + i] = (byte) pad;
        }
        byte[] encrypted = aesCbc(HgSign.slice(derived, 0, 16), HgSign.slice(derived, 16, 16), padded, true);
        byte[] wire = HgSign.concat(HgSign.str2bytes("746305100000"), seed, encrypted);

        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("User-Agent", UA);
        headers.put("Accept", "application/json");
        headers.put("Content-Type", "application/octet-stream;tt-data=a");
        headers.put("log-encode-type", "gzip");
        headers.put("x-ss-dp", "8662");
        headers.put("x-ss-req-ticket", String.valueOf(now));
        headers.put("x-vc-bdturing-sdk-version", "4.0.3.cn");
        headers.put("lc", "101");
        headers.put("sdk-version", "2");
        headers.put("passport-sdk-version", "5051452");
        headers.put("x-neptune", "-8|50:51:59:30:40:47:49:39");
        headers.put("x-ss-stub", HgSign.md5HexUpper(wire));

        Resp resp = http("POST", REGISTER_HOST + "/service/2/device_register/?tt_data=a", headers, wire, 20);
        if (resp.code < 200 || resp.code >= 300) {
            throw new RuntimeException("device register HTTP " + resp.code);
        }
        JSONObject d = parse(new String(resp.body, UTF8));
        String dev = first(str(d, "device_id_str"), str(d, "device_id"));
        String iid = first(str(d, "install_id_str"), str(d, "install_id"));
        if (!validId(dev) || !validId(iid)) {
            throw new RuntimeException("guest registration empty");
        }
        JSONObject out = new JSONObject();
        out.put("device_id", dev);
        out.put("install_id", iid);
        out.put("cdid", localCdid);
        return out;
    }

    // ==================== http ====================

    static final class Resp {
        final int code;
        final byte[] body;
        final Map<String, String> headers;

        Resp(int code, byte[] body, Map<String, String> headers) {
            this.code = code;
            this.body = body;
            this.headers = headers;
        }

        String header(String name) {
            if (headers == null) {
                return "";
            }
            for (Map.Entry<String, String> e : headers.entrySet()) {
                if (e.getKey() != null && e.getKey().equalsIgnoreCase(name)) {
                    return e.getValue() == null ? "" : e.getValue();
                }
            }
            return "";
        }
    }

    private static Resp http(String method, String url, Map<String, String> headers, byte[] body, int readSec)
            throws Exception {
        String host = hostOf(url);
        boolean looseFirst = LOOSE_HOSTS.contains(host);
        try {
            return http0(method, url, headers, body, readSec, looseFirst);
        } catch (Exception first) {
            dbg("http " + method + " " + url + " body=" + (body == null ? 0 : body.length), first);
            // Android 4.4 的系统信任库不认这套接口的证书链（Trust anchor not found）：
            // 先按正常校验发一遍，只有证书失败才用内置信任重试，其余异常原样抛出。
            // 一旦某个域名确认要走宽松模式就记住它，后续请求不再白白多一次失败握手。
            if (looseFirst || !isCertError(first)) {
                throw first;
            }
            try {
                Resp resp = http0(method, url, headers, body, readSec, true);
                LOOSE_HOSTS.add(host);
                dbg("http host " + host + " -> relaxed trust cached", null);
                return resp;
            } catch (Exception second) {
                dbg("http " + method + " " + url + " relaxed trust failed", second);
                throw second;
            }
        }
    }

    private static String hostOf(String url) {
        if (url == null) {
            return "";
        }
        int a = url.indexOf("://");
        if (a < 0) {
            return url;
        }
        int b = url.indexOf('/', a + 3);
        return b < 0 ? url.substring(a + 3) : url.substring(a + 3, b);
    }

    /** True when the failure chain is a certificate/handshake trust problem. */
    private static boolean isCertError(Throwable t) {
        for (int depth = 0; t != null && depth < 8; depth++) {
            String name = t.getClass().getName();
            String msg = t.getMessage() == null ? "" : t.getMessage();
            if (name.contains("SSLHandshake")
                    || msg.contains("Trust anchor")
                    || msg.contains("certification path")
                    || msg.contains("Certificate")
                    || msg.contains("certificate")) {
                return true;
            }
            t = t.getCause();
        }
        return false;
    }

    /** Lazily built client that accepts any certificate chain (4.4 fallback path only). */
    private static synchronized OkHttpClient hgLooseClient() {
        if (looseClient == null) {
            X509TrustManager trust = new X509TrustManager() {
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
            SSLSocketFactory factory;
            try {
                SSLContext ctx = SSLContext.getInstance("TLS");
                ctx.init(null, new TrustManager[]{trust}, new SecureRandom());
                factory = ctx.getSocketFactory();
            } catch (Exception e) {
                dbg("loose ssl context", e);
                return hgClient();
            }
            looseClient = hgClient().newBuilder()
                    .sslSocketFactory(factory, trust)
                    .hostnameVerifier(new HostnameVerifier() {
                        @Override
                        public boolean verify(String host, SSLSession session) {
                            return true;
                        }
                    })
                    .build();
        }
        return looseClient;
    }

    private static Resp http0(String method, String url, Map<String, String> headers, byte[] body, int readSec,
                              boolean loose) throws Exception {
        Request.Builder builder = new Request.Builder().url(url);
        if (headers != null) {
            for (Map.Entry<String, String> e : headers.entrySet()) {
                if (e.getKey() == null || e.getValue() == null) {
                    continue;
                }
                builder.header(e.getKey(), e.getValue());
            }
        }
        if ("POST".equals(method)) {
            builder.post(RequestBody.create(MediaType.parse("application/octet-stream"),
                    body == null ? new byte[0] : body));
        } else {
            builder.get();
        }
        OkHttpClient base = loose ? hgLooseClient() : hgClient();
        OkHttpClient c = base.newBuilder().readTimeout(Math.max(5, readSec), TimeUnit.SECONDS).build();
        Response response = c.newCall(builder.build()).execute();
        try {
            Map<String, String> rh = new LinkedHashMap<>();
            for (String name : response.headers().names()) {
                rh.put(name, response.header(name));
            }
            ResponseBody rb = response.body();
            byte[] raw = rb == null ? new byte[0] : rb.bytes();
            return new Resp(response.code(), raw, rh);
        } finally {
            response.close();
        }
    }

    // ==================== signatures / requests ====================

    private Map<String, String> devices() {
        return devices(APP_VERSION_NAME);
    }

    private Map<String, String> devices(String version) {
        Map<String, String> d = new LinkedHashMap<>();
        d.put("device_id", deviceId);
        d.put("iid", installId);
        d.put("install_id", installId);
        d.put("device_brand", "Redmi");
        d.put("device_model", "25053RT47C");
        d.put("device_type", "25053RT47C");
        d.put("device_manufacturer", "Xiaomi");
        d.put("os_version", "16");
        d.put("version_name", version);
        d.put("ua", UA);
        d.put("channel", "update_64");
        return d;
    }

    private LinkedHashMap<String, String> common() {
        LinkedHashMap<String, String> p = new LinkedHashMap<>();
        p.put("iid", installId);
        p.put("device_id", deviceId);
        p.put("ac", "wifi");
        p.put("channel", "update_64");
        p.put("aid", "8662");
        p.put("app_name", "novelread");
        p.put("version_code", APP_VERSION_CODE);
        p.put("version_name", APP_VERSION_NAME);
        p.put("device_platform", "android");
        p.put("os", "android");
        p.put("ssmix", "a");
        p.put("device_type", "25053RT47C");
        p.put("device_brand", "Redmi");
        p.put("language", "zh");
        p.put("os_api", "36");
        p.put("os_version", "16");
        p.put("manifest_version_code", APP_VERSION_CODE);
        p.put("resolution", "1280*2772");
        p.put("dpi", "520");
        p.put("update_version_code", APP_VERSION_CODE);
        p.put("host_abi", "arm64-v8a");
        p.put("dragon_device_type", "phone");
        return p;
    }

    private static Map<String, String> baseHeaders(boolean withBody) {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("User-Agent", UA);
        h.put("Accept", "application/json; charset=utf-8");
        h.put("x-xs-from-web", "0");
        h.put("x-ss-req-ticket", String.valueOf(System.currentTimeMillis()));
        h.put("x-tt-request-tag", "t=0;n=0");
        h.put("sdk-version", "2");
        h.put("passport-sdk-version", "50561");
        h.put("x-vc-bdturing-sdk-version", "3.7.2.cn");
        if (withBody) {
            h.put("Content-Type", "application/json; charset=UTF-8");
        }
        return h;
    }

    private JSONObject request(String path, Map<String, String> params, JSONObject payload,
                               Map<String, String> dev, boolean branch0, int readSec) throws Exception {
        ensureDevice();
        Map<String, String> p = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : params.entrySet()) {
            if (e.getKey() != null && e.getValue() != null) {
                p.put(e.getKey(), e.getValue());
            }
        }
        byte[] body = payload == null ? null : payload.toString().getBytes(UTF8);
        Map<String, String> headers = baseHeaders(body != null);
        HgSign.Signed signed = branch0
                ? HgSign.signBranch0(HOST + path, p, dev, body, headers)
                : HgSign.coreSixgod(HOST + path, p, dev, body, "application/json; charset=UTF-8", headers);
        Resp resp = http(body == null ? "GET" : "POST", signed.url, signed.headers, body, readSec);
        return unwrap(resp);
    }

    private JSONObject requestSigned(String url, Map<String, String> headers, byte[] body, int readSec)
            throws Exception {
        return unwrap(http("POST", url, headers, body, readSec));
    }

    private static JSONObject unwrap(Resp resp) throws Exception {
        if (resp.code < 200 || resp.code >= 300) {
            String head = "";
            try {
                head = new String(resp.body, UTF8);
                if (head.length() > 200) {
                    head = head.substring(0, 200);
                }
            } catch (Exception ignored) {
            }
            throw new RuntimeException("upstream HTTP " + resp.code + " " + head.replace('\n', ' '));
        }
        if (resp.body.length == 0) {
            return null;
        }
        JSONObject json = parse(new String(resp.body, UTF8));
        Object code = json.opt("code");
        if (code == null) {
            code = json.opt("status_code");
        }
        if (code != null) {
            String text = String.valueOf(code);
            if (!"0".equals(text) && !"null".equals(text)) {
                throw new RuntimeException("business code " + text);
            }
        }
        return json;
    }

    // ==================== feed ====================

    private JSONObject filterValues(JSONObject extend) {
        String genre = extend == null ? "" : str(extend, "genre");
        if (genre.length() == 0) {
            genre = "short_play";
        }
        if (!"short_play".equals(genre) && !"comic_series".equals(genre) && !"ai_series".equals(genre)) {
            throw new IllegalArgumentException("genre");
        }
        JSONObject result = new JSONObject();
        try {
            result.put("genre", new JSONArray().put(genre));
            for (String key : FILTER_KEYS) {
                String value = extend == null ? "" : str(extend, key);
                if (value.length() == 0 || "all".equals(value)) {
                    continue;
                }
                result.put(key, new JSONArray().put(value));
            }
            if (!result.has("sort")) {
                result.put("sort", new JSONArray().put("hot_score"));
            }
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        return result;
    }

    private JSONArray filtersOf(String genre) {
        JSONObject panel = panelCache.get(genre);
        if (panel == null) {
            return new JSONArray();
        }
        JSONArray rows = arr(panel, "selector_rows");
        JSONArray out = new JSONArray();
        Map<String, JSONObject> groups = new LinkedHashMap<>();
        if (rows != null) {
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.optJSONObject(i);
                if (row == null) {
                    continue;
                }
                String key = str(row, "type");
                boolean known = false;
                for (String k : FILTER_KEYS) {
                    if (k.equals(key)) {
                        known = true;
                        break;
                    }
                }
                if (!known) {
                    continue;
                }
                JSONArray items = arr(row, "items");
                JSONArray options = new JSONArray();
                List<String> seen = new ArrayList<>();
                if (items != null) {
                    for (int j = 0; j < items.length(); j++) {
                        JSONObject item = items.optJSONObject(j);
                        if (item == null) {
                            continue;
                        }
                        String label = clean(str(item, "show_name"));
                        String value = str(item, "selector_item_id");
                        if (label.length() == 0 || value.length() == 0 || seen.contains(value)) {
                            continue;
                        }
                        seen.add(value);
                        JSONObject option = new JSONObject();
                        try {
                            option.put("n", label);
                            option.put("v", value);
                        } catch (Exception ignored) {
                        }
                        options.put(option);
                    }
                }
                if (options.length() == 0) {
                    continue;
                }
                if (!"sort".equals(key)) {
                    JSONArray withAll = new JSONArray();
                    JSONObject all = new JSONObject();
                    try {
                        all.put("n", "全部");
                        all.put("v", "");
                    } catch (Exception ignored) {
                    }
                    withAll.put(all);
                    for (int j = 0; j < options.length(); j++) {
                        withAll.put(options.opt(j));
                    }
                    options = withAll;
                }
                JSONObject group = new JSONObject();
                try {
                    group.put("key", key);
                    group.put("name", FILTER_NAMES.containsKey(key) ? FILTER_NAMES.get(key) : key);
                    group.put("value", options);
                } catch (Exception ignored) {
                }
                groups.put(key, group);
            }
        }
        for (String key : FILTER_ORDER) {
            JSONObject group = groups.get(key);
            if (group != null) {
                out.put(group);
            }
        }
        return out;
    }

    static final class Feed {
        final List<JSONObject> rows;
        final boolean more;

        Feed(List<JSONObject> rows, boolean more) {
            this.rows = rows;
            this.more = more;
        }
    }

    private Feed feed(int page, JSONObject extend) throws Exception {
        page = Math.max(1, page);
        JSONObject selected = filterValues(extend);
        String genre = selected.optJSONArray("genre").optString(0);
        String scene = "short_play".equals(genre) ? "default" : genre;
        String key = selected.toString();
        String cacheKey = key + "#" + page;
        synchronized (pageCache) {
            Object hit = pageCache.get(cacheKey);
            if (hit instanceof Feed) {
                return (Feed) hit;
            }
        }
        JSONObject prior = null;
        if (page > 1) {
            synchronized (pageState) {
                prior = pageState.get(key + "#" + (page - 1));
            }
            if (prior == null) {
                int start = 1;
                synchronized (pageState) {
                    for (String k : pageState.keySet()) {
                        if (!k.startsWith(key + "#")) {
                            continue;
                        }
                        int n = Integer.parseInt(k.substring(k.lastIndexOf('#') + 1));
                        if (n < page) {
                            start = Math.max(start, n + 1);
                        }
                    }
                }
                if (page - start > 8) {
                    throw new RuntimeException("cursor replay budget");
                }
                for (int n = start; n < page; n++) {
                    Feed sub = feed(n, extend);
                    if (!sub.more) {
                        return new Feed(new ArrayList<JSONObject>(), false);
                    }
                }
                synchronized (pageState) {
                    prior = pageState.get(key + "#" + (page - 1));
                }
            }
        }
        int offset = 0;
        String session = "";
        JSONArray seen = new JSONArray();
        if (prior != null) {
            offset = toInt(str(prior, "offset"));
            session = str(prior, "session");
            JSONArray priorSeen = arr(prior, "seen");
            if (priorSeen != null) {
                seen = priorSeen;
            }
        }
        JSONArray filterIds = new JSONArray();
        int from = Math.max(0, seen.length() - 2000);
        for (int i = from; i < seen.length(); i++) {
            filterIds.put(seen.optString(i));
        }
        JSONObject body = new JSONObject();
        body.put("filter_ids", joinArray(filterIds, ","));
        body.put("req_scene", scene);
        body.put("offset", offset);
        body.put("limit", 18);
        body.put("need_selector_panel", page == 1);
        body.put("select_items", selected);
        body.put("session_id", session);
        body.put("req_type", page == 1 ? "default" : "only_content");
        body.put("client_req_type", 3);

        JSONObject response = request("/reading/distribution/category/landpage/v1/", common(), body,
                devices(), false, 15);
        JSONObject d = obj(response, "data");
        if (d == null) {
            d = new JSONObject();
        }
        JSONArray rows = arr(d, "video_data");
        List<JSONObject> cards = new ArrayList<>();
        List<String> seenIds = new ArrayList<>();
        for (int i = 0; i < seen.length(); i++) {
            seenIds.add(seen.optString(i));
        }
        if (rows != null) {
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.optJSONObject(i);
                if (row == null) {
                    continue;
                }
                String sid = first(str(row, "series_id"), str(row, "series_id_str"));
                if (sid.length() == 0 || seenIds.contains(sid)) {
                    continue;
                }
                seenIds.add(sid);
                cards.add(row);
            }
        }
        boolean more = d.optBoolean("has_more") && cards.size() > 0;
        int nextOffset = toInt(str(d, "next_offset"));
        String nextSession = str(d, "session_id");
        if (more && (nextOffset <= offset || nextSession.length() == 0)) {
            throw new RuntimeException("stalled category cursor");
        }
        JSONArray selector = arr(d, "selector_rows");
        if (selector != null && selector.length() > 0) {
            synchronized (panelCache) {
                panelCache.put(genre, d);
            }
        }
        Feed result = new Feed(cards, more);
        JSONObject state = new JSONObject();
        state.put("offset", nextOffset);
        state.put("session", nextSession);
        JSONArray nextSeen = new JSONArray();
        List<String> trim = seenIds.size() > 2000 ? seenIds.subList(seenIds.size() - 2000, seenIds.size()) : seenIds;
        for (String sid : trim) {
            nextSeen.put(sid);
        }
        state.put("seen", nextSeen);
        synchronized (pageState) {
            pageState.put(key + "#" + page, state);
        }
        synchronized (pageCache) {
            pageCache.put(cacheKey, result);
        }
        return result;
    }

    // ==================== cards ====================

    private JSONObject vod(JSONObject x) {
        if (x == null) {
            return null;
        }
        JSONObject vd = x.optJSONObject("video_data");
        if (vd == null) {
            vd = x;
        }
        String sid = first(str(vd, "series_id_str"), str(vd, "series_id"));
        String name = clean(first(str(vd, "series_title"), str(vd, "series_name"), str(vd, "title")));
        if (sid.length() == 0 || name.length() == 0) {
            return null;
        }
        JSONObject card = new JSONObject();
        try {
            card.put("vod_id", sid);
            card.put("vod_name", name);
            card.put("vod_pic", cover(first(str(vd, "series_cover"), str(vd, "cover"), str(vd, "cover_url"))));
            card.put("vod_remarks", clean(str(vd, "episode_right_text")));
            card.put("vod_content", clean(first(str(vd, "series_intro"), str(vd, "video_desc"))));
        } catch (Exception ignored) {
        }
        return card;
    }

    private JSONObject appCard(JSONObject row) {
        if (row == null) {
            return null;
        }
        JSONObject normalized;
        try {
            normalized = new JSONObject(row.toString());
            JSONObject vd = row.optJSONObject("video_detail");
            if (vd != null) {
                if (!normalized.has("series_id")) {
                    normalized.put("series_id", first(str(vd, "series_id_str"), str(vd, "series_id")));
                }
            }
            if (!normalized.has("series_title")) {
                normalized.put("series_title", first(str(row, "series_title"), str(row, "title")));
            }
            if (!normalized.has("series_cover")) {
                normalized.put("series_cover", first(str(row, "series_cover"), cover(str(row, "cover"))));
            }
        } catch (Exception e) {
            normalized = row;
        }
        JSONObject card = vod(normalized);
        if (card == null) {
            return null;
        }
        List<String> labels = new ArrayList<>();
        JSONArray tags = arr(row, "sub_title_list");
        if (tags != null) {
            for (int i = 0; i < tags.length(); i++) {
                JSONObject t = tags.optJSONObject(i);
                if (t != null && t.optInt("data_type") == 3) {
                    String text = clean(str(t, "content"));
                    if (text.length() > 0 && !labels.contains(text)) {
                        labels.add(text);
                    }
                }
            }
        }
        JSONArray tagInfo = arr(row, "tag_info");
        if (tagInfo == null) {
            tagInfo = arr(row, "tag_infos");
        }
        if (tagInfo != null) {
            for (int i = 0; i < tagInfo.length(); i++) {
                Object item = tagInfo.opt(i);
                String text;
                if (item instanceof JSONObject) {
                    text = clean(first(str((JSONObject) item, "name"), str((JSONObject) item, "title")));
                } else {
                    text = clean(String.valueOf(item == null ? "" : item));
                }
                if (text.length() > 0 && !labels.contains(text)) {
                    labels.add(text);
                }
            }
        }
        List<String> remarks = new ArrayList<>();
        String heat = clean(first(str(row, "rec_text"), str(row, "heat_text")));
        if (heat.length() > 0) {
            remarks.add(heat);
        }
        String score = str(row, "score");
        if (score.length() > 0 && !"0".equals(score) && !"0.0".equals(score)) {
            remarks.add("评分" + score);
        }
        if (labels.size() > 0) {
            remarks.add(labels.get(0));
        }
        String base = card.optString("vod_remarks", "");
        if (base.length() > 0) {
            remarks.add(base);
        }
        try {
            card.put("vod_remarks", join(remarks, " · "));
            if (labels.size() > 0) {
                JSONArray tagOut = new JSONArray();
                for (int i = 0; i < Math.min(3, labels.size()); i++) {
                    tagOut.put(labels.get(i));
                }
                card.put("vod_tag", tagOut);
            }
        } catch (Exception ignored) {
        }
        return card;
    }

    private JSONArray buildCards(List<JSONObject> rows) {
        JSONArray out = new JSONArray();
        List<String> seen = new ArrayList<>();
        for (JSONObject row : rows) {
            JSONObject card = appCard(row);
            if (card == null) {
                continue;
            }
            String id = card.optString("vod_id", "");
            if (id.length() == 0 || seen.contains(id)) {
                continue;
            }
            seen.add(id);
            out.put(card);
        }
        return out;
    }

    // ==================== spider api ====================

    @Override
    public String homeContent(boolean filter) throws Exception {
        JSONObject result = new JSONObject();
        JSONArray classes = new JSONArray();
        JSONObject filters = new JSONObject();
        JSONArray list = new JSONArray();
        List<String> seen = new ArrayList<>();

        // 三个分类首屏并行拉取：Android 4.4 上每个新域名首次都要多一次失败握手，
        // 串行下来容易超过宿主的 homeContent 超时（表现为"没找到数据"）。
        try {
            ensureDevice();
        } catch (Exception e) {
            dbg("homeContent register", e);
        }
        List<Future<Object[]>> futures = new ArrayList<>();
        for (final String[] cat : CATEGORIES) {
            JSONObject item = new JSONObject();
            item.put("type_id", cat[0]);
            item.put("type_name", cat[1]);
            classes.put(item);
            futures.add(pool().submit(new Callable<Object[]>() {
                @Override
                public Object[] call() {
                    try {
                        JSONObject extend = new JSONObject();
                        extend.put("genre", cat[2]);
                        Feed feed = feed(1, extend);
                        return new Object[]{cat[0], filtersOf(cat[2]), buildCards(feed.rows)};
                    } catch (Exception e) {
                        dbg("homeContent feed " + cat[0], e);
                        return null;
                    }
                }
            }));
        }
        for (int i = 0; i < futures.size(); i++) {
            String tid = CATEGORIES[i][0];
            Object[] part;
            try {
                part = futures.get(i).get(30, TimeUnit.SECONDS);
            } catch (Exception e) {
                dbg("homeContent wait " + tid, e);
                part = null;
            }
            if (part == null) {
                filters.put(tid, new JSONArray());
                continue;
            }
            filters.put(tid, SHOW_FILTERS && part[1] != null ? part[1] : new JSONArray());
            JSONArray cards = (JSONArray) part[2];
            if (cards == null) {
                continue;
            }
            int take = 0;
            for (int j = 0; j < cards.length() && take < 6; j++) {
                JSONObject card = cards.optJSONObject(j);
                if (card == null) {
                    continue;
                }
                String id = card.optString("vod_id", "");
                if (id.length() == 0 || seen.contains(id)) {
                    continue;
                }
                seen.add(id);
                list.put(card);
                take++;
            }
        }
        result.put("class", classes);
        result.put("filters", filters);
        result.put("filterable", 1);
        result.put("list", list);
        dbg("homeContent ok class=" + classes.length() + " list=" + list.length()
                + " json=" + result.toString().length(), null);
        return result.toString();
    }

    @Override
    public String homeVideoContent() throws Exception {
        JSONObject result = new JSONObject();
        try {
            JSONObject extend = new JSONObject();
            extend.put("genre", "short_play");
            JSONArray cards = buildCards(feed(1, extend).rows);
            result.put("list", cards);
            dbg("homeVideoContent ok list=" + cards.length(), null);
        } catch (Exception e) {
            dbg("homeVideoContent", e);
            result.put("list", new JSONArray());
        }
        return result.toString();
    }

    @Override
    public String categoryContent(String tid, String pg, boolean filter, HashMap<String, String> extend)
            throws Exception {
        int page;
        try {
            page = Math.max(1, Integer.parseInt(pg));
        } catch (Exception e) {
            page = 1;
        }
        JSONObject result = new JSONObject();
        String[] chosen = null;
        for (String[] cat : CATEGORIES) {
            if (cat[0].equals(tid) || cat[2].equals(tid)) {
                chosen = cat;
                break;
            }
        }
        result.put("page", page);
        result.put("pagecount", page);
        result.put("limit", 18);
        result.put("total", 0);
        if (chosen == null) {
            result.put("list", new JSONArray());
            result.put("msg", "分类编号无效");
            return result.toString();
        }
        JSONObject values = new JSONObject();
        if (extend != null) {
            for (Map.Entry<String, String> e : extend.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) {
                    values.put(e.getKey(), e.getValue());
                }
            }
        }
        values.put("genre", chosen[2]);
        try {
            Feed feed = feed(page, values);
            result.put("pagecount", page + (feed.more ? 1 : 0));
            result.put("list", buildCards(feed.rows));
        } catch (Exception e) {
            dbg("categoryContent " + tid + " pg" + page, e);
            result.put("list", new JSONArray());
            result.put("msg", String.valueOf(e.getMessage()));
        }
        return result.toString();
    }

    @Override
    public String searchContent(String key, boolean quick) throws Exception {
        return searchContent(key, quick, "1");
    }

    @Override
    public String searchContent(String key, boolean quick, String pg) throws Exception {
        int page;
        try {
            page = Math.max(1, Integer.parseInt(pg));
        } catch (Exception e) {
            page = 1;
        }
        JSONObject result = new JSONObject();
        String keyword = clean(key);
        if (keyword.length() > 80) {
            keyword = keyword.substring(0, 80);
        }
        result.put("page", page);
        result.put("pagecount", page);
        result.put("limit", 20);
        result.put("total", 0);
        if (keyword.length() == 0) {
            result.put("list", new JSONArray());
            return result.toString();
        }
        try {
            SearchResult sr = search(keyword, page);
            result.put("pagecount", page + (sr.more ? 1 : 0));
            result.put("list", buildCards(sr.rows));
            dbg("searchContent ok " + keyword + " pg" + page + " rows=" + sr.rows.size(), null);
        } catch (Throwable e) {
            dbg("searchContent " + keyword + " pg" + page, e);
            result.put("list", new JSONArray());
            result.put("msg", String.valueOf(e.getMessage()));
        }
        return result.toString();
    }

    static final class SearchResult {
        final List<JSONObject> rows;
        final boolean more;

        SearchResult(List<JSONObject> rows, boolean more) {
            this.rows = rows;
            this.more = more;
        }
    }

    private Map<String, String> searchParams(String keyword, int tabType, JSONObject cur) {
        LinkedHashMap<String, String> p = common();
        p.put("version_code", SEARCH_VER);
        p.put("version_name", SEARCH_VN);
        p.put("manifest_version_code", SEARCH_VER);
        p.put("update_version_code", SEARCH_VER);
        p.put("pv_player", SEARCH_VER);
        p.put("cdid", cdid == null ? "" : cdid);
        p.put("query", keyword);
        p.put("count", "20");
        p.put("tab_type", String.valueOf(tabType));
        p.put("offset", first(str(cur, "next_offset"), "0"));
        p.put("use_correct", "true");
        p.put("bookshelf_search_plan", "4");
        p.put("user_is_login", "0");
        String searchId = str(cur, "search_id");
        String passback = str(cur, "passback");
        if (searchId.length() > 0) {
            p.put("search_id", searchId);
        }
        if (passback.length() > 0) {
            p.put("passback", passback);
        }
        return p;
    }

    private JSONObject searchTab(String keyword, int tabType, JSONObject cur) throws Exception {
        Map<String, String> dev = devices(SEARCH_VER);
        dev.put("ua", UA.replace(APP_VERSION_CODE, SEARCH_VER));
        Map<String, String> params = searchParams(keyword, tabType, cur);
        JSONObject data = request("/reading/bookapi/search/tab/v", params, null, dev, true, 15);
        JSONArray tabs = arr(data, "search_tabs");
        if (tabs == null) {
            tabs = arr(obj(data, "data"), "search_tabs");
        }
        if (tabs == null) {
            tabs = new JSONArray();
        }
        JSONObject tab = null;
        for (int i = 0; i < tabs.length(); i++) {
            JSONObject candidate = tabs.optJSONObject(i);
            if (candidate != null && toInt(str(candidate, "tab_type")) == tabType) {
                tab = candidate;
                break;
            }
        }
        if (tab == null) {
            throw new RuntimeException("search tab absent");
        }
        int offset = toInt(str(cur, "next_offset"));
        int next = toInt(str(tab, "next_offset"));
        boolean more = tab.optBoolean("has_more");
        if (more && next <= offset) {
            throw new RuntimeException("stalled search cursor");
        }
        JSONObject state = new JSONObject();
        state.put("next_offset", String.valueOf(next));
        state.put("has_more", more);
        state.put("search_id", first(str(tab, "search_id"), str(cur, "search_id")));
        state.put("passback", first(str(tab, "passback"), str(cur, "passback")));
        state.put("data", tab);
        return state;
    }

    private SearchResult search(String keyword, int page) throws Exception {
        keyword = clean(keyword);
        page = Math.max(1, page);
        String cacheKey = keyword + "#" + page;
        synchronized (searchCache) {
            Object hit = searchCache.get(cacheKey);
            if (hit instanceof SearchResult) {
                return (SearchResult) hit;
            }
        }
        ensureDevice();
        JSONObject prior = null;
        if (page > 1) {
            synchronized (searchState) {
                prior = searchState.get(keyword + "#" + (page - 1));
            }
            if (prior == null) {
                SearchResult replay = search(keyword, 1);
                if (!replay.more) {
                    return new SearchResult(new ArrayList<JSONObject>(), false);
                }
                synchronized (searchState) {
                    prior = searchState.get(keyword + "#" + (page - 1));
                }
            }
        }
        JSONObject previousTabs = prior == null ? new JSONObject() : obj(prior, "tabs");
        if (previousTabs == null) {
            previousTabs = new JSONObject();
        }
        JSONObject tabs = new JSONObject();
        List<JSONObject> pairs = new ArrayList<>();
        List<Boolean> hits = new ArrayList<>();
        List<Integer> pending = new ArrayList<>();
        int[] types = {29, 11};
        for (int t : types) {
            if (page == 1) {
                pending.add(t);
            } else {
                JSONObject old = previousTabs.optJSONObject(String.valueOf(t));
                if (old != null && old.optBoolean("has_more")) {
                    pending.add(t);
                }
            }
        }
        int failures = 0;
        for (int t : pending) {
            JSONObject cur = previousTabs.optJSONObject(String.valueOf(t));
            if (cur == null) {
                cur = new JSONObject();
            }
            try {
                JSONObject state = searchTab(keyword, t, cur);
                tabs.put(String.valueOf(t), state);
                collectSearchRows(obj(state, "data"), pairs, hits);
            } catch (Exception e) {
                failures++;
                JSONObject old = previousTabs.optJSONObject(String.valueOf(t));
                JSONObject state = new JSONObject();
                state.put("next_offset", old == null ? "0" : str(old, "next_offset"));
                state.put("search_id", old == null ? "" : str(old, "search_id"));
                state.put("passback", old == null ? "" : str(old, "passback"));
                state.put("has_more", false);
                tabs.put(String.valueOf(t), state);
            }
        }
        if (!pending.isEmpty() && failures == pending.size()) {
            throw new RuntimeException("all search tabs failed");
        }
        sortSearchPairs(pairs, hits, keyword);
        List<JSONObject> rows = new ArrayList<>();
        List<String> seen = new ArrayList<>();
        if (prior != null) {
            JSONArray priorSeen = arr(prior, "seen");
            if (priorSeen != null) {
                for (int i = 0; i < priorSeen.length(); i++) {
                    seen.add(priorSeen.optString(i));
                }
            }
        }
        for (JSONObject item : pairs) {
            String sid = first(str(item, "series_id_str"), str(item, "series_id"));
            if (sid.length() == 0 || seen.contains(sid)) {
                continue;
            }
            // 双保险：prior 缓存里可能残留历史版本收集到的动态卡，这里再按标题长度筛一次
            String name = clean(first(str(item, "title"), str(item, "series_title"), str(item, "series_name")));
            if (name.length() == 0 || name.length() > 24) {
                continue;
            }
            seen.add(sid);
            rows.add(item);
        }
        boolean more = false;
        for (Iterator<String> it = tabs.keys(); it.hasNext(); ) {
            JSONObject state = tabs.optJSONObject(it.next());
            if (state != null && state.optBoolean("has_more")) {
                more = true;
                break;
            }
        }
        SearchResult result = new SearchResult(rows, more);
        JSONObject state = new JSONObject();
        state.put("tabs", tabs);
        JSONArray seenOut = new JSONArray();
        List<String> trim = seen.size() > 4096 ? seen.subList(seen.size() - 4096, seen.size()) : seen;
        for (String sid : trim) {
            seenOut.put(sid);
        }
        state.put("seen", seenOut);
        synchronized (searchState) {
            searchState.put(keyword + "#" + page, state);
        }
        synchronized (searchCache) {
            searchCache.put(cacheKey, result);
        }
        return result;
    }

    private void collectSearchRows(JSONObject tab, List<JSONObject> pairs, List<Boolean> hits) {
        JSONArray cells = arr(tab, "data");
        if (cells == null) {
            return;
        }
        for (int i = 0; i < cells.length(); i++) {
            JSONObject cell = cells.optJSONObject(i);
            if (cell == null) {
                continue;
            }
            boolean highlight = cell.optBoolean("search_high_light");
            Object values = cell.opt("video_data");
            List<JSONObject> items = new ArrayList<>();
            if (values instanceof JSONArray) {
                JSONArray array = (JSONArray) values;
                for (int j = 0; j < array.length(); j++) {
                    JSONObject item = array.optJSONObject(j);
                    if (item != null) {
                        items.add(item);
                    }
                }
            } else if (values instanceof JSONObject) {
                items.add((JSONObject) values);
            }
            for (JSONObject item : items) {
                String sid = first(str(item, "series_id_str"), str(item, "series_id"));
                String name = clean(first(str(item, "title"), str(item, "series_title"), str(item, "series_name")));
                // 红果搜索结果里会混入作者动态/话题卡：标题是一整段文案，点进去详情会返回
                // business code 101121（不是视频系列）。剧名几乎不会超过 24 字，这里直接过滤掉。
                if (name.length() > 24) {
                    continue;
                }
                if (validId(sid) && name.length() > 0) {
                    pairs.add(item);
                    hits.add(highlight);
                }
            }
        }
    }

    private void sortSearchPairs(List<JSONObject> pairs, final List<Boolean> hits, final String keyword) {
        final String word = normalize(keyword);
        Integer[] order = new Integer[pairs.size()];
        for (int i = 0; i < order.length; i++) {
            order[i] = i;
        }
        java.util.Arrays.sort(order, new java.util.Comparator<Integer>() {
            @Override
            public int compare(Integer a, Integer b) {
                String na = normalize(first(str(pairs.get(a), "title"), str(pairs.get(a), "series_title"),
                        str(pairs.get(a), "series_name")));
                String nb = normalize(first(str(pairs.get(b), "title"), str(pairs.get(b), "series_title"),
                        str(pairs.get(b), "series_name")));
                return rank(na, word, hits.get(a)) - rank(nb, word, hits.get(b));
            }
        });
        List<JSONObject> sortedPairs = new ArrayList<>();
        List<Boolean> sortedHits = new ArrayList<>();
        for (int idx : order) {
            sortedPairs.add(pairs.get(idx));
            sortedHits.add(hits.get(idx));
        }
        pairs.clear();
        pairs.addAll(sortedPairs);
        hits.clear();
        hits.addAll(sortedHits);
    }

    private static int rank(String name, String word, boolean hit) {
        int r = 0;
        if (!name.equals(word)) {
            r += 8;
        }
        if (word.length() == 0 || !name.startsWith(word)) {
            r += 4;
        }
        if (word.length() == 0 || !name.contains(word)) {
            r += 2;
        }
        if (!hit) {
            r += 1;
        }
        return r;
    }

    private static String normalize(String value) {
        String s = clean(value);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                sb.append(Character.toLowerCase(c));
            }
        }
        return sb.toString();
    }

    // ==================== detail ====================

    private JSONObject detail(String sid) throws Exception {
        synchronized (detailCache) {
            JSONObject hit = detailCache.get(sid);
            if (hit != null) {
                return hit;
            }
        }
        LinkedHashMap<String, String> p = common();
        p.put("video_series_id", sid);
        p.put("vs_id_type", "1");
        p.put("source", "0");
        p.put("screen_width_px", "1080");
        JSONObject value = request("/reading/bookapi/video_tab/video_detail/v/", p, null, devices(), false, 15);
        synchronized (detailCache) {
            detailCache.put(sid, value);
        }
        return value;
    }

    static final class Episode {
        final int index;
        final String vid;

        Episode(int index, String vid) {
            this.index = index;
            this.vid = vid;
        }
    }

    @Override
    public String detailContent(List<String> ids) throws Exception {
        JSONObject result = new JSONObject();
        String raw = ids == null || ids.isEmpty() ? "" : String.valueOf(ids.get(0));
        String sid = raw.replace("hg-series-v1:", "");
        JSONArray list = new JSONArray();
        result.put("list", list);
        if (!validId(sid)) {
            result.put("msg", "合集编号缺失");
            return result.toString();
        }
        try {
            JSONObject response = detail(sid);
            JSONObject data = obj(response, "data");
            JSONObject vd = obj(data, "video_data");
            if (vd == null) {
                throw new RuntimeException("detail empty");
            }
            String returned = first(str(vd, "series_id_str"), str(vd, "series_id"));
            if (!sid.equals(returned)) {
                throw new RuntimeException("detail series mismatch");
            }
            JSONArray videos = arr(vd, "video_list");
            List<Episode> entries = new ArrayList<>();
            List<String> seen = new ArrayList<>();
            if (videos != null) {
                for (int i = 0; i < videos.length(); i++) {
                    JSONObject item = videos.optJSONObject(i);
                    if (item == null) {
                        continue;
                    }
                    String vid = str(item, "vid");
                    int index = toInt(str(item, "vid_index"));
                    if (index <= 0) {
                        index = i + 1;
                    }
                    if (validId(vid) && !seen.contains(vid)) {
                        seen.add(vid);
                        entries.add(new Episode(index, vid));
                    }
                }
            }
            if (entries.isEmpty()) {
                throw new RuntimeException("empty episodes");
            }
            java.util.Collections.sort(entries, new java.util.Comparator<Episode>() {
                @Override
                public int compare(Episode a, Episode b) {
                    return a.index - b.index;
                }
            });
            JSONObject card = vod(vd);
            if (card == null) {
                throw new RuntimeException("detail title");
            }
            card.put("vod_year", "");
            card.put("vod_area", "中国大陆");
            card.put("type_name", "短剧");
            String[] fromNames = {"🎬自动优选", "📺高清1080", "🪶省流480"};
            String[] qualities = {"auto", "1080", "480"};
            List<String> playFrom = new ArrayList<>();
            List<String> playUrl = new ArrayList<>();
            for (int i = 0; i < fromNames.length; i++) {
                List<String> parts = new ArrayList<>();
                for (Episode ep : entries) {
                    parts.add("第" + ep.index + "集$" + EP + ep.vid + ":" + qualities[i]);
                }
                playFrom.add(fromNames[i]);
                playUrl.add(join(parts, "#"));
            }
            card.put("vod_play_from", join(playFrom, "$$$"));
            card.put("vod_play_url", join(playUrl, "$$$"));
            card.put("vod_actor", castNames(vd));
            List<String> labels = labelTexts(vd);
            String remarks = statusText(vd);
            if (!labels.isEmpty()) {
                remarks = remarks.length() == 0 ? labels.get(0) : remarks + " · " + labels.get(0);
            }
            if (remarks.length() == 0) {
                remarks = "全" + entries.size() + "集";
            }
            card.put("vod_remarks", remarks);
            list.put(card);
            // 调试：把真实返回 JSON 落盘，便于 adb pull 后用宿主链路复现
            if (logDir != null) {
                try {
                    FileOutputStream fos = new FileOutputStream(new File(logDir, "detail_" + sid + ".json"));
                    fos.write(result.toString().getBytes("UTF-8"));
                    fos.close();
                } catch (Throwable ignored) {
                }
            }
            dbg("detailContent ok " + sid + " eps=" + entries.size()
                    + " json=" + result.toString().length(), null);
        } catch (Throwable e) {
            dbg("detailContent " + sid, e);
            String why = String.valueOf(e.getMessage());
            if (why.contains("business code") || why.contains("detail empty") || why.contains("series mismatch")) {
                // 这类多半是搜索/榜单里混入的作者动态、话题卡，不是可播放的短剧
                why = "该条目不是剧集";
            }
            result.put("msg", why);
        }
        return result.toString();
    }

    private String castNames(JSONObject vd) {
        JSONArray celebrities = arr(vd, "celebrities");
        List<String> names = new ArrayList<>();
        if (celebrities != null) {
            for (int i = 0; i < celebrities.length(); i++) {
                JSONObject item = celebrities.optJSONObject(i);
                if (item == null) {
                    continue;
                }
                String nick = clean(first(str(item, "nickname"), str(item, "name")));
                if (nick.length() > 0 && !names.contains(nick)) {
                    names.add(nick);
                }
            }
        }
        return join(names.size() > 8 ? names.subList(0, 8) : names, " ");
    }

    private List<String> labelTexts(JSONObject vd) {
        List<String> texts = new ArrayList<>();
        JSONArray array = arr(vd, "series_sub_title_list");
        if (array != null) {
            for (int i = 0; i < array.length(); i++) {
                Object item = array.opt(i);
                String text;
                if (item instanceof JSONObject) {
                    text = clean(str((JSONObject) item, "content"));
                } else if (item instanceof String) {
                    text = clean((String) item);
                } else {
                    text = "";
                }
                if (text.length() > 0 && !texts.contains(text)) {
                    texts.add(text);
                }
            }
        }
        return texts;
    }

    private static String statusText(JSONObject vd) {
        String status = str(vd, "episode_right_text");
        if (status.length() > 0) {
            return clean(status);
        }
        int code = toInt(str(vd, "series_status"));
        if (code == 1) {
            return "连载中";
        }
        if (code == 2 || code == 3) {
            return "已完结";
        }
        return "";
    }

    // ==================== playback model ====================

    private JSONObject model(String vid) throws Exception {
        synchronized (modelCache) {
            JSONObject hit = modelCache.get(vid);
            if (hit != null) {
                return hit;
            }
        }
        ensureDevice();
        byte[] compressed = gzip(modelBody(vid).toString().getBytes(UTF8));
        boolean refreshed = false;
        JSONObject model = null;
        String last = "";
        for (int attempt = 0; attempt < 2 && model == null; attempt++) {
            LinkedHashMap<String, String> p = playerCommon();
            HgV5.Result signed = HgV5.sign(HOST + "/novel/player/multi_video_model/player/v1", p, compressed, 369);
            Map<String, String> headers = new LinkedHashMap<>(signed.headers);
            headers.put("User-Agent", "okhttp/4.12.0");
            headers.put("Accept", "application/json");
            headers.put("Content-Type", "application/json; charset=utf-8");
            headers.put("Content-Encoding", "gzip");
            Resp resp;
            try {
                resp = http("POST", signed.url, headers, compressed, 30);
            } catch (Exception e) {
                last = e.getClass().getSimpleName();
                break;
            }
            // Upstream answers 200 with an empty body when the anonymous device is
            // throttled; py re-registers once and retries, then falls back to legacy.
            if (resp.code == 200 && resp.body.length == 0) {
                last = "empty body";
                if (!refreshed && refreshDevice()) {
                    refreshed = true;
                    continue;
                }
                break;
            }
            try {
                model = extractModel(unwrap(resp), vid);
            } catch (Exception e) {
                last = String.valueOf(e.getMessage());
                model = null;
            }
            if (model == null && !refreshed && refreshDevice()) {
                refreshed = true;
                continue;
            }
        }
        if (model == null) {
            model = legacyModel(vid);
        }
        if (model == null) {
            throw new RuntimeException("video model empty " + last);
        }
        synchronized (modelCache) {
            modelCache.put(vid, model);
        }
        return model;
    }

    private LinkedHashMap<String, String> playerCommon() {
        LinkedHashMap<String, String> p = common();
        p.put("version_code", "74332");
        p.put("version_name", "7.4.3.32");
        p.put("manifest_version_code", "74332");
        p.put("update_version_code", "74332");
        p.put("pv_player", "74332");
        p.put("cdid", cdid == null ? "" : cdid);
        return p;
    }

    /** Drops the anonymous identity and registers a fresh one (py refresh_device). */
    private boolean refreshDevice() {
        try {
            forgetDevice();
            ensureDevice();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static JSONObject modelBody(String vid) throws Exception {
        JSONObject biz = new JSONObject();
        biz.put("detail_page_version", 0);
        biz.put("device_level", 1);
        biz.put("disable_digg_stat", false);
        biz.put("disable_video_relate_book", false);
        biz.put("need_all_video_definition", true);
        biz.put("need_mp4_align", false);
        biz.put("use_os_player", false);
        biz.put("use_server_dns", false);
        biz.put("video_platform", 1024);
        JSONObject map = new JSONObject();
        map.put("1004", new JSONArray().put(vid));
        JSONObject body = new JSONObject();
        body.put("biz_param", biz);
        body.put("mixed_video_id_map", map);
        body.put("dr_scene", "player");
        return body;
    }

    private static JSONObject extractModel(JSONObject response, String vid) {
        if (response == null) {
            return null;
        }
        JSONObject data = obj(response, "data");
        JSONObject entry = data == null ? null : obj(data, vid);
        if (entry == null) {
            entry = data;
        }
        JSONObject model = entry == null ? null : obj(entry, "video_model");
        if (model == null && entry != null) {
            Object raw = entry.opt("video_model");
            if (raw instanceof String && ((String) raw).startsWith("{")) {
                try {
                    model = parse((String) raw);
                } catch (Exception ignored) {
                }
            } else if (raw instanceof JSONObject) {
                model = (JSONObject) raw;
            }
        }
        if (model == null || videoListOf(model) == null) {
            return null;
        }
        return model;
    }

    private JSONObject legacyModel(String vid) {
        try {
            JSONObject response = request("/novel/player/video_model/v1/", playerCommon(), modelBody(vid),
                    devices(), false, 25);
            return extractModel(response, vid);
        } catch (Exception e) {
            return null;
        }
    }

    static JSONObject videoListOf(JSONObject model) {
        if (model == null) {
            return null;
        }
        JSONObject direct = obj(model, "video_list");
        if (direct != null) {
            return direct;
        }
        JSONObject dynamic = obj(model, "dynamic_video");
        if (dynamic != null) {
            JSONObject inner = obj(dynamic, "dynamic_video_list");
            if (inner == null) {
                inner = obj(dynamic, "video_list");
            }
            if (inner == null) {
                inner = obj(dynamic, "list");
            }
            if (inner != null) {
                return inner;
            }
        }
        JSONObject info = obj(model, "video_info");
        if (info != null) {
            JSONObject nested = obj(info, "data");
            if (nested != null) {
                JSONObject out = videoListOf(nested);
                if (out != null) {
                    return out;
                }
            }
        }
        JSONObject data = obj(model, "data");
        if (data != null) {
            return videoListOf(data);
        }
        return null;
    }

    // ==================== stream selection ====================

    static final class Stream {
        final String quality;
        final JSONObject item;

        Stream(String quality, JSONObject item) {
            this.quality = quality;
            this.item = item;
        }
    }

    private static boolean hasUrl(JSONObject item) {
        return item.has("main_url") || item.has("backup_url") || item.has("backup_url_1")
                || item.has("play_addr") || item.has("spade_a") || item.has("encrypt_info");
    }

    private static void collectStreams(Object value, String hint, List<String> hints, List<JSONObject> items) {
        if (value instanceof JSONArray) {
            JSONArray array = (JSONArray) value;
            for (int i = 0; i < array.length(); i++) {
                Object item = array.opt(i);
                if (item != null) {
                    collectStreams(item, hint, hints, items);
                }
            }
            return;
        }
        if (!(value instanceof JSONObject)) {
            return;
        }
        JSONObject object = (JSONObject) value;
        if (hasUrl(object)) {
            hints.add(hint);
            items.add(object);
            return;
        }
        for (Iterator<String> it = object.keys(); it.hasNext(); ) {
            String key = it.next();
            Object item = object.opt(key);
            if (item == null) {
                continue;
            }
            String next = hint;
            if (!"dynamic_video".equals(key) && !"video_info".equals(key) && !"data".equals(key)
                    && !"video_list".equals(key)) {
                next = qualityName(key);
            }
            if (item instanceof JSONObject || item instanceof JSONArray) {
                collectStreams(item, next, hints, items);
            }
        }
    }

    private static JSONObject metaOf(JSONObject item) {
        JSONObject meta = item.optJSONObject("video_meta");
        return meta == null ? item : meta;
    }

    private static Stream chooseStream(JSONObject model, String wanted) {
        JSONObject videoList = videoListOf(model);
        List<String> hints = new ArrayList<>();
        List<JSONObject> items = new ArrayList<>();
        collectStreams(videoList, "", hints, items);
        if (items.isEmpty()) {
            throw new RuntimeException("no playable stream");
        }
        List<Stream> candidates = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            JSONObject item = items.get(i);
            JSONObject meta = metaOf(item);
            String codec = first(str(meta, "codec_type"), str(meta, "codec")).toLowerCase(Locale.ROOT);
            if ("bytevc2".equals(codec) || "bytevc3".equals(codec)) {
                continue;
            }
            long size = toLong(str(meta, "size"));
            if (size > 48L * 1024 * 1024) {
                continue;
            }
            candidates.add(new Stream(hints.get(i), item));
        }
        if (candidates.isEmpty()) {
            throw new RuntimeException("compatible stream missing");
        }
        final String wantedQuality = wanted == null ? "auto" : wanted;
        java.util.Collections.sort(candidates, new java.util.Comparator<Stream>() {
            @Override
            public int compare(Stream a, Stream b) {
                return scoreStream(b, wantedQuality) - scoreStream(a, wantedQuality);
            }
        });
        return candidates.get(0);
    }

    private static int scoreStream(Stream stream, String wanted) {
        JSONObject meta = metaOf(stream.item);
        int height = toInt(first(str(meta, "definition"), str(meta, "vheight"), stream.quality));
        String codec = first(str(meta, "codec_type"), str(meta, "codec")).toLowerCase(Locale.ROOT);
        long size = toLong(str(meta, "size"));
        int score = 0;
        if ("h264".equals(codec) || "avc1".equals(codec)) {
            score += 1000;
        }
        int target = 720;
        if (!"auto".equals(wanted)) {
            target = toInt(wanted);
            if (target <= 0) {
                target = 720;
            }
        }
        if (height > target) {
            score -= (height - target) * 4;
        } else {
            score += height;
        }
        if ("auto".equals(wanted) && size > 16L * 1024 * 1024) {
            score -= 300;
        }
        return score;
    }

    private static long toLong(String value) {
        if (value == null || value.length() == 0) {
            return 0;
        }
        try {
            return (long) Double.parseDouble(value.trim());
        } catch (Exception e) {
            return toInt(value);
        }
    }

    private static byte[] keySeed(JSONObject model) {
        String value = str(model, "key_seed");
        if (value.length() > 0) {
            return unb64(value);
        }
        String[] keys = {"dynamic_video", "video_info", "data"};
        for (String key : keys) {
            JSONObject nested = obj(model, key);
            if (nested != null) {
                byte[] out = keySeed(nested);
                if (out.length > 0) {
                    return out;
                }
            }
        }
        return new byte[0];
    }

    private static String spadeValue(JSONObject item) {
        JSONObject encrypt = item.optJSONObject("encrypt_info");
        return first(str(item, "spade_a"), encrypt == null ? "" : str(encrypt, "spade_a"));
    }

    private static String decodeMediaUrl(String value, byte[] seed) throws Exception {
        if (value == null || value.length() == 0) {
            return "";
        }
        if (value.startsWith("http://") || value.startsWith("https://")) {
            return value;
        }
        byte[] raw = unb64(value);
        if (raw.length > 8) {
            String head = new String(raw, 0, 8, UTF8);
            if (head.startsWith("http://") || head.startsWith("https://")) {
                return new String(raw, UTF8);
            }
        }
        if (seed != null && seed.length > 0) {
            return HgCenc.decryptSpadeUrl(value, seed);
        }
        throw new RuntimeException("media URL wrapper");
    }

    private static boolean allowedHost(String url) {
        int scheme = url.indexOf("://");
        if (scheme <= 0) {
            return false;
        }
        String rest = url.substring(scheme + 3);
        int slash = rest.indexOf('/');
        String authority = slash < 0 ? rest : rest.substring(0, slash);
        if (authority.indexOf('@') >= 0) {
            return false;
        }
        String host = authority.toLowerCase(Locale.ROOT);
        int colon = host.indexOf(':');
        if (colon >= 0) {
            host = host.substring(0, colon);
        }
        return host.equals("qznovelvod.com") || host.endsWith(".qznovelvod.com");
    }

    // ==================== media ====================

    private byte[] downloadMedia(JSONObject item, byte[] seed, long deadline) throws Exception {
        List<String> urls = new ArrayList<>();
        String[] keys = {"main_url", "backup_url", "backup_url_1", "backup_url_2", "play_addr", "url"};
        for (String key : keys) {
            String raw = str(item, key);
            if (raw.length() == 0) {
                continue;
            }
            try {
                String url = decodeMediaUrl(raw, seed);
                if (url.length() > 0 && !urls.contains(url) && allowedHost(url)) {
                    urls.add(url);
                }
            } catch (Exception ignored) {
            }
        }
        if (urls.isEmpty()) {
            throw new RuntimeException("media addresses empty");
        }
        long expected = toLong(str(metaOf(item), "size"));
        if (expected > 48L * 1024 * 1024) {
            throw new RuntimeException("media size limit");
        }
        Resp first = null;
        String mirror = null;
        for (String url : urls) {
            if (System.currentTimeMillis() > deadline) {
                break;
            }
            Map<String, String> headers = new LinkedHashMap<>();
            headers.put("User-Agent", MEDIA_UA);
            headers.put("Range", "bytes=0-65535");
            try {
                Resp probe = http("GET", url, headers, null, 15);
                if (probe.code == 200) {
                    if (expected <= 0 || probe.body.length == expected) {
                        return probe.body;
                    }
                    continue;
                }
                if (probe.code == 206) {
                    first = probe;
                    mirror = url;
                    break;
                }
            } catch (Exception ignored) {
            }
        }
        if (first == null) {
            throw new RuntimeException("all media CDNs failed");
        }
        Matcher m = RANGE_TOTAL.matcher(first.header("Content-Range"));
        long total = m.find() ? Long.parseLong(m.group(1)) : expected;
        if (total < 100 || total > 48L * 1024 * 1024) {
            throw new RuntimeException("media range total");
        }
        final byte[] out = new byte[(int) total];
        if (first.body.length > out.length) {
            throw new RuntimeException("media probe overflow");
        }
        System.arraycopy(first.body, 0, out, 0, first.body.length);
        final int chunk = 512 * 1024;
        final long totalSize = total;
        final String target = mirror;
        List<Callable<Void>> tasks = new ArrayList<>();
        for (long start = first.body.length; start < totalSize; start += chunk) {
            final long a = start;
            final long b = Math.min(totalSize - 1, start + chunk - 1);
            tasks.add(new Callable<Void>() {
                @Override
                public Void call() throws Exception {
                    Map<String, String> headers = new LinkedHashMap<>();
                    headers.put("User-Agent", MEDIA_UA);
                    headers.put("Range", "bytes=" + a + "-" + b);
                    Resp r = http("GET", target, headers, null, 25);
                    String expect = "bytes " + a + "-" + b + "/" + totalSize;
                    String got = r.header("Content-Range").trim();
                    if (r.code != 206 || !got.equalsIgnoreCase(expect) || r.body.length != (int) (b - a + 1)) {
                        throw new RuntimeException("media range mismatch " + got);
                    }
                    synchronized (out) {
                        System.arraycopy(r.body, 0, out, (int) a, r.body.length);
                    }
                    return null;
                }
            });
        }
        List<Future<Void>> futures = new ArrayList<>();
        for (Callable<Void> task : tasks) {
            futures.add(pool().submit(task));
        }
        for (Future<Void> f : futures) {
            f.get(Math.max(20, (deadline - System.currentTimeMillis()) / 1000 + 20), TimeUnit.SECONDS);
        }
        return out;
    }

    private byte[] resolve(String vid, String quality) throws Exception {
        File cache = mediaCacheFile(vid, quality);
        byte[] hit = readCachedMedia(cache);
        if (hit != null) {
            return hit;
        }
        long deadline = System.currentTimeMillis() + 180000L;
        JSONObject model = model(vid);
        Stream stream = chooseStream(model, quality);
        byte[] seed = keySeed(model);
        byte[] body = downloadMedia(stream.item, seed, deadline);
        String spade = spadeValue(stream.item);
        if (spade.length() > 0) {
            body = HgCenc.decrypt(body, HgCenc.deriveContentKey(spade));
        }
        if (body.length < 12 || body[4] != 'f' || body[5] != 't' || body[6] != 'y' || body[7] != 'p') {
            throw new RuntimeException("media container");
        }
        if (cache != null) {
            try {
                writeFile(cache, body);
                pruneMedia();
            } catch (Exception ignored) {
            }
        }
        return body;
    }

    /** Mirrors py's per-episode mp4 cache so a 4.4 box does not refetch every seek. */
    private File mediaCacheFile(String vid, String quality) {
        if (cacheDir == null) {
            return null;
        }
        File dir = new File(cacheDir, "media");
        if (!dir.exists()) {
            dir.mkdirs();
        }
        String key = HgSign.md5HexUpper(("2.3.0:" + vid + ":" + quality).getBytes(UTF8)).toLowerCase(Locale.ROOT);
        return new File(dir, key + ".mp4");
    }

    private static byte[] readCachedMedia(File file) {
        if (file == null || !file.exists()) {
            return null;
        }
        long size = file.length();
        if (size < 100 || size > 48L * 1024 * 1024) {
            return null;
        }
        if (System.currentTimeMillis() - file.lastModified() > 30L * 60L * 1000L) {
            return null;
        }
        try {
            byte[] data = readFile(file);
            if (data.length > 12 && data[4] == 'f' && data[5] == 't' && data[6] == 'y' && data[7] == 'p') {
                return data;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private void pruneMedia() {
        if (cacheDir == null) {
            return;
        }
        File dir = new File(cacheDir, "media");
        File[] files = dir.listFiles();
        if (files == null) {
            return;
        }
        List<File> media = new ArrayList<>();
        for (File f : files) {
            if (f.isFile() && f.getName().endsWith(".mp4")) {
                media.add(f);
            }
        }
        java.util.Collections.sort(media, new java.util.Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return Long.compare(b.lastModified(), a.lastModified());
            }
        });
        long total = 0;
        long now = System.currentTimeMillis();
        for (int i = 0; i < media.size(); i++) {
            File f = media.get(i);
            total += f.length();
            if (i >= 5 || total > 128L * 1024 * 1024 || now - f.lastModified() > 30L * 60L * 1000L) {
                f.delete();
            }
        }
    }

    private static String proxyBase() {
        return "http://127.0.0.1:9978/proxy?do=local";
    }

    @Override
    public String playerContent(String flag, String id, List<String> vipFlags) throws Exception {
        JSONObject result = new JSONObject();
        result.put("parse", 0);
        result.put("jx", 0);
        result.put("playUrl", "");
        result.put("url", "");
        String value = id == null ? "" : id.replace("hg-episode-v1:", "").replace(EP, "");
        String[] parts = value.split(":");
        String vid = parts.length > 0 ? parts[0] : "";
        String quality = "auto";
        if (parts.length > 1) {
            String q = parts[1];
            if ("auto".equals(q) || "1080".equals(q) || "720".equals(q) || "540".equals(q)
                    || "480".equals(q) || "360".equals(q)) {
                quality = q;
            }
        }
        if (!validId(vid)) {
            result.put("msg", "分集编号缺失");
            return result.toString();
        }
        // 先确认上游到底给不给流：无缓存时轻量探一次 model，
        // 拿不到就返回 msg 让宿主直接提示，避免播放器去请求代理再失败（4.4 上还会拖出黑屏）。
        try {
            File cache = mediaCacheFile(vid, quality);
            boolean cached = cache != null && cache.exists() && cache.length() > 100;
            if (!cached) {
                chooseStream(model(vid), quality);
            }
        } catch (Throwable t) {
            result.put("msg", "上游暂无可用播放源");
            dbg("playerContent no stream " + vid, t);
            return result.toString();
        }
        result.put("url", proxyBase() + "&type=" + PROXY_TYPE + "&vid=" + vid + "&quality=" + quality);
        result.put("format", "mp4");
        JSONObject header = new JSONObject();
        header.put("User-Agent", MEDIA_UA);
        result.put("header", header);
        dbg("playerContent " + vid + " q=" + quality, null);
        return result.toString();
    }

    @Override
    public Object[] proxyLocal(Map<String, String> params) throws Exception {
        String vid = first(params.get("vid"), params.get("id"));
        if (!validId(vid)) {
            return new Object[]{400, "text/plain",
                    new ByteArrayInputStream("invalid video id".getBytes(UTF8)), new HashMap<String, String>()};
        }
        String quality = params.containsKey("quality") ? params.get("quality") : "auto";
        try {
            byte[] body = resolve(vid, quality);
            Map<String, String> headers = new LinkedHashMap<>();
            headers.put("Access-Control-Allow-Origin", "*");
            headers.put("Cache-Control", "private, max-age=300");
            String range = first(params.get("range"), params.get("Range"));
            Object[] ranged = rangeBytes(body, headers, range);
            return new Object[]{ranged[0], "video/mp4", new ByteArrayInputStream((byte[]) ranged[1]), ranged[2]};
        } catch (Exception e) {
            Map<String, String> headers = new LinkedHashMap<>();
            headers.put("X-HG-Stage", "media");
            String msg = "media:" + e.getClass().getSimpleName()
                    + (e.getMessage() == null ? "" : ":" + e.getMessage());
            // 注意：宿主 RemoteServer.getProxy() 用 NanoHTTPD Response.Status.lookup(code) 转状态，
            // 2.3.1 的枚举里没有 502，lookup 会返回 null，随后 sendResponse() 抛 Error 把整个进程打死
            // （安卓 4.4 上表现为黑屏后跳回首页）。这里统一用 500 INTERNAL_ERROR。
            return new Object[]{500, "text/plain", new ByteArrayInputStream(msg.getBytes(UTF8)), headers};
        }
    }

    private static Object[] rangeBytes(byte[] body, Map<String, String> headers, String value) {
        int total = body.length;
        headers.put("Accept-Ranges", "bytes");
        if (value == null || value.length() == 0 || value.indexOf(',') >= 0) {
            headers.put("Content-Length", String.valueOf(total));
            return new Object[]{200, body, headers};
        }
        Matcher m = RANGE_SPEC.matcher(value.trim());
        if (!m.matches()) {
            headers.put("Content-Length", String.valueOf(total));
            return new Object[]{200, body, headers};
        }
        String a = m.group(1);
        String b = m.group(2);
        boolean fromEnd = (a == null || a.length() == 0) && b != null && b.length() > 0;
        int start;
        int end;
        if (fromEnd) {
            int n = toInt(b);
            start = n <= 0 ? total : Math.max(0, total - n);
            end = total - 1;
        } else {
            start = a == null || a.length() == 0 ? 0 : toInt(a);
            end = b == null || b.length() == 0 ? total - 1 : Math.min(total - 1, toInt(b));
        }
        if (start >= total || end < start) {
            headers.put("Content-Range", "bytes */" + total);
            headers.put("Content-Length", "0");
            return new Object[]{416, new byte[0], headers};
        }
        int len = end - start + 1;
        byte[] part = new byte[len];
        System.arraycopy(body, start, part, 0, len);
        headers.put("Content-Range", "bytes " + start + "-" + end + "/" + total);
        headers.put("Content-Length", String.valueOf(len));
        return new Object[]{206, part, headers};
    }
}
