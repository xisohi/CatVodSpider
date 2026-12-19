package com.github.catvod.spider;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;
import android.util.Log;

import com.github.catvod.crawler.Spider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.spec.RSAPrivateKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 瓜子影视（协议 3.0.6.5，参照第三方加固壳 WexAiGuaZi 的协议复刻）
 *
 * 运行环境约束：宿主 jar 里只有 com.github.catvod.crawler.*，
 * 所以只使用 JDK + org.json + android.util.Base64，
 * Android 4.4(API19) 起可直接运行（全部用 javax.crypto / 手写 HTTP）。
 *
 * 协议要点（与旧 3.0.3.2 版完全不同，故整体重写）：
 *   1. 请求 form：token/token_id/phone_type/time/phone_model/keys/request_key/app_id/ad_version/signature
 *   2. request_key = hex大写( AES-CBC-PKCS5(body, keyHex, ivHex) )   （注意是 hex，不是 base64）
 *   3. keys        = Base64( RSA-PKCS1("{"key":"<16hex>","iv":"<16hex>"}") )
 *   4. signature   = MD5("token_id=.,token=.,phone_type=.,request_key=.,app_id=.,time=.,keys=." + SALT).toUpperCase()
 *   5. 响应：keys(base64) --RSA私钥--> {key,iv} ；response_key(hex) --AES--> 业务 JSON
 */
public class Guazi extends Spider {

    // ==================== 常量 ====================
    private static final String TAG = "Guazi";

    private static final String[] HOSTS = {
            "https://sdapi.jgmewb4n.com",
            "https://api.p76mu6jj.com",
            "https://api.rzk2tkr9.com",
            "https://sdapi.cvnfdfgq.com",
            "https://sdapi.xp835x6v.com"
    };

    private static final String RSA_PUB =
            "MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDUM5+/y8sPsWkd1/RQS64X259EUwxFXFE5HlA65MqrxnPs0JqoSRojSDy5QhwvROlaD6TwRQHKMY2OAZ6SnQeUJsChTEFIR9qUkwrs3/MVUMxjsv6JS6Oe/juclyJGTgVmDhB55EafXsD0SQYVj/QXXsxR6ewR5E2kL52yAAD4yQIDAQAB";

    private static final String RSA_PRIV =
            "MIICdgIBADANBgkqhkiG9w0BAQEFAASCAmAwggJcAgEAAoGAe6hKrWLi1zQmjTT1ozbE4QdFeJGNxubxld6GrFGximxfMsMB6BpJhpcTouAqywAFppiKetUBBbXwYsYU1wNr648XVmPmCMCy4rY8vdliFnbMUj086DU6Z+/oXBdWU3/b1G0DN3E9wULRSwcKZT3wj/cCI1vsCm3gj2R5SqkA9Y0CAwEAAQKBgAJH+4CxV0/zBVcLiBCHvSANm0l7HetybTh/j2p0Y1sTXro4ALwAaCTUeqdBjWiLSo9lNwDHFyq8zX90+gNxa7c5EqcWV9FmlVXr8VhfBzcZo1nXeNdXFT7tQ2yah/odtdcx+vRMSGJd1t/5k5bDd9wAvYdIDblMAg+wiKKZ5KcdAkEA1cCakEN4NexkF5tHPRrR6XOY/XHfkqXxEhMqmNbB9U34saTJnLWIHC8IXys6Qmzz30TtzCjuOqKRRy+FMM4TdwJBAJQZFPjsGC+RqcG5UvVMiMPhnwe/bXEehShK86yJK/g/UiKrO87h3aEu5gcJqBygTq3BBBoH2md3pr/W+hUMWBsCQQChfhTIrdDinKi6lRxrdBnn0Ohjg2cwuqK5zzU9p/N+S9x7Ck8wUI53DKm8jUJE8WAG7WLj/oCOWEh+ic6NIwTdAkEAj0X8nhx6AXsgCYRql1klbqtVmL8+95KZK7PnLWG/IfjQUy3pPGoSaZ7fdquG8bq8oyf5+dzjE/oTXcByS6+XRQJAP/5ciy1bL3NhUhsaOVy55MHXnPjdcTX0FaLi+ybXZIfIQ2P4rb19mVq1feMbCXhz+L1rG8oat5lYKfpe8k83ZA==";

    private static final String SALT = "*&zvdvdvddbfikkkumtmdwqppp?|4Y!s!2br";

    private static final String VER = "3.0.6.5";
    private static final String API_CODE = "GZ0007";

    /** 设备指纹：0品牌 1品牌 2型号 3设备 4设备 5平台 6版本 7设备 8unknown */
    private static final String[] DEV = {
            "Xiaomi", "Xiaomi", "Redmi K30", "phoenix", "phoenix",
            "qcom", "QKQ1.191014.001", "phoenix", "unknown"
    };

    /** 首次运行默认凭证（已在 3.0.6.5 服务端实测可登录，可被 SharedPreferences 覆盖） */
    private static final String DEF_DEVICE_KEY = "85FCE90D5D5BD3D8C64422B493CFDF5657474AE2";
    private static final String DEF_OLD_KEY = "ayamqqkpH7IDAFaivU9S1P9u";
    private static final String DEF_PHONE_MODEL = "xiaomi-redmik30";

    private static final String SP_NAME = "guazi_31065";

    // ==================== 状态 ====================
    private static String sHost;
    private static String sDeviceKey = DEF_DEVICE_KEY;
    private static String sOldKey = DEF_OLD_KEY;
    private static String sPhoneModel = DEF_PHONE_MODEL;
    private static String sToken = "";
    private static SharedPreferences sSp;

    /** 分类：id -> 名称 */
    private static final String[][] CATS = {
            {"1", "电影"}, {"2", "电视剧"}, {"3", "动漫"}, {"4", "综艺"},
            {"64", "短剧"}, {"74", "AI漫剧"}, {"73", "电影解说"},
            {"72", "音乐"}, {"71", "体育解说"}, {"70", "电竞解说"}
    };

    // ==================== 生命周期 ====================
    @Override
    public void init(Context context, String extend) throws Exception {
        super.init(context, extend);
        if (context != null) {
            try {
                sSp = context.getSharedPreferences(SP_NAME, Context.MODE_PRIVATE);
                sDeviceKey = sSp.getString("device_key", DEF_DEVICE_KEY);
                sOldKey = sSp.getString("old_key", DEF_OLD_KEY);
                sPhoneModel = sSp.getString("phone_model", DEF_PHONE_MODEL);
                sToken = sSp.getString("token", "");
            } catch (Throwable e) {
                Log.e(TAG, "init prefs fail", e);
            }
        }
        // 登录失败绝不能抛出：否则宿主会判定该源不可用（连分类都出不来）。
        // 放这里先尝试一次，真失败也留到具体请求时重试。
        try {
            if (sToken == null || sToken.length() == 0) login();
            dlog("init ok tokenLen=" + (sToken == null ? 0 : sToken.length()) + " host=" + sHost);
        } catch (Throwable e) {
            dlog("init login FAIL: " + e);
            Log.e(TAG, "init login fail", e);
        }
    }

    private static void saveAuth() {
        if (sSp == null) return;
        try {
            sSp.edit()
                    .putString("device_key", sDeviceKey)
                    .putString("old_key", sOldKey)
                    .putString("phone_model", sPhoneModel)
                    .putString("token", sToken)
                    .apply();
        } catch (Throwable ignored) {
        }
    }

    /** 调试日志：同时写 logcat 和 /sdcard/Guazi.log（4.4 盒子的 logcat 抓不到 app 日志） */
    private static void dlog(String msg) {
        Log.i(TAG, msg);
        try {
            java.io.FileWriter fw = new java.io.FileWriter("/sdcard/Guazi.log", true);
            fw.write(new java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.US)
                    .format(new java.util.Date()) + " " + msg + "\n");
            fw.close();
        } catch (Throwable ignored) {
        }
    }

    // ==================== 内容接口 ====================
    @Override
    public String homeContent(boolean filter) throws Exception {
        JSONObject result = new JSONObject();
        JSONArray classes = new JSONArray();
        for (String[] c : CATS) {
            JSONObject o = new JSONObject();
            o.put("type_id", c[0]);
            o.put("type_name", c[1]);
            classes.put(o);
        }
        result.put("class", classes);

        try {
            JSONObject body = new JSONObject();
            body.put("pid", "1");
            JSONObject data = call("/App/IndexList/index", body);
            JSONArray list = data.optJSONArray("list");
            if (list != null && list.length() > 0) {
                JSONArray videos = new JSONArray();
                for (int i = 0; i < list.length(); i++) {
                    JSONObject v = list.optJSONObject(i);
                    if (v == null) continue;
                    JSONObject o = new JSONObject();
                    o.put("vod_id", v.optString("vod_id"));
                    o.put("vod_name", v.optString("vod_name"));
                    o.put("vod_pic", v.optString("vod_pic"));
                    o.put("vod_remarks", v.optString("new_continue"));
                    videos.put(o);
                }
                result.put("list", videos);
            }
        } catch (Throwable e) {
            // 首页推荐失败不影响分类
        }
        return result.toString();
    }

    @Override
    public String categoryContent(String tid, String pg, boolean filter, HashMap<String, String> extend) throws Exception {
        try {
            int page = 1;
            try {
                page = Integer.parseInt(pg);
            } catch (Throwable ignored) {
            }
            if (page < 1) page = 1;

            JSONObject body = new JSONObject();
            body.put("class", "");
            body.put("area", "");
            body.put("year", "");
            body.put("sort", "");
            body.put("sub", defaultSub(tid));
            body.put("pageSize", "30");
            body.put("page", String.valueOf(page));
            body.put("tid", tid);

            JSONObject data = call("/App/IndexList/indexList", body);
            JSONArray list = data.optJSONArray("list");

            JSONObject result = new JSONObject();
            result.put("page", page);
            result.put("pagecount", 9999);
            result.put("limit", 30);
            result.put("total", data.optInt("total", 9999));

            JSONArray videos = new JSONArray();
            if (list != null) {
                for (int i = 0; i < list.length(); i++) {
                    JSONObject v = list.optJSONObject(i);
                    if (v == null) continue;
                    JSONObject o = new JSONObject();
                    o.put("vod_id", v.optString("vod_id"));
                    o.put("vod_name", v.optString("vod_name"));
                    o.put("vod_pic", v.optString("vod_pic"));
                    o.put("vod_remarks", v.optString("new_continue"));
                    videos.put(o);
                }
            }
            result.put("list", videos);
            dlog("categoryContent tid=" + tid + " page=" + page + " count=" + videos.length());
            return result.toString();
        } catch (Throwable e) {
            dlog("categoryContent FAIL tid=" + tid + " pg=" + pg + " err=" + e);
            Log.e(TAG, "categoryContent fail", e);
            throw e;
        }
    }

    /** 各分类无筛选时的默认 sub 值（服务端要求） */
    private static String defaultSub(String tid) {
        if ("1".equals(tid)) return "5";
        if ("2".equals(tid)) return "12";
        if ("3".equals(tid)) return "30";
        if ("4".equals(tid)) return "22";
        return "";
    }

    @Override
    public String detailContent(List<String> ids) throws Exception {
        String vodId = ids.get(0);

        // 1) 影片详情
        JSONObject body = new JSONObject();
        body.put("token_id", "");
        body.put("vod_id", vodId);
        JSONObject data = call("/App/IndexPlay/playInfo", body);
        JSONObject info = data.optJSONObject("vodInfo");
        if (info == null) info = new JSONObject();

        JSONObject vod = new JSONObject();
        vod.put("vod_id", vodId);
        vod.put("vod_name", info.optString("vod_name"));
        vod.put("vod_pic", info.optString("vod_pic"));
        vod.put("vod_year", info.optString("vod_year"));
        vod.put("vod_area", info.optString("vod_area"));
        vod.put("vod_actor", info.optString("vod_actor"));
        vod.put("vod_director", info.optString("vod_director"));
        vod.put("vod_content", info.optString("vod_use_content"));
        String remark = info.optString("new_continue");
        if (remark.isEmpty()) remark = info.optString("vod_total");
        vod.put("vod_remarks", remark);

        // 2) 线路
        JSONObject dBody = new JSONObject();
        dBody.put("d_id", vodId);
        JSONObject dData = call("/App/Resource/Vod/showOne", dBody);
        JSONArray clouds = dData.optJSONArray("vurl_clouds");

        List<String> fromNames = new ArrayList<String>();
        List<String> fromUrls = new ArrayList<String>();

        if (clouds != null) {
            for (int i = 0; i < clouds.length(); i++) {
                JSONObject cloud = clouds.optJSONObject(i);
                if (cloud == null) continue;
                String cid = cloud.optString("id");
                String cname = cloud.optString("name");
                String cdesc = cloud.optString("description");

                String lineName = cname;
                if (cdesc != null && cdesc.length() > 0 && !cdesc.equals(cname)) lineName = cname + "-" + cdesc;
                if (lineName.length() == 0) lineName = "线路" + (i + 1);

                try {
                    JSONObject vBody = new JSONObject();
                    vBody.put("vurl_cloud_id", cid);
                    vBody.put("vod_d_id", vodId);
                    JSONObject vData = call("/App/Resource/Vurl/show", vBody);
                    JSONArray eps = vData.optJSONArray("list");
                    if (eps == null || eps.length() == 0) continue;

                    StringBuilder sb = new StringBuilder();
                    for (int k = 0; k < eps.length(); k++) {
                        JSONObject ep = eps.optJSONObject(k);
                        if (ep == null) continue;
                        String title = ep.optString("title");
                        if (title == null || title.length() == 0) title = String.valueOf(k + 1);

                        String param = pickParam(ep);
                        if (param == null || param.length() == 0) continue;
                        if (sb.length() > 0) sb.append('#');
                        sb.append(title).append('$').append(param);
                    }
                    if (sb.length() == 0) continue;
                    fromNames.add(lineName);
                    fromUrls.add(sb.toString());
                } catch (Throwable ignored) {
                }
            }
        }

        if (fromNames.isEmpty()) {
            // 保底：不给线路时也能看到详情
            fromNames.add("瓜子影视");
            fromUrls.add("空$");
        }

        StringBuilder fn = new StringBuilder();
        StringBuilder fu = new StringBuilder();
        for (int i = 0; i < fromNames.size(); i++) {
            if (i > 0) {
                fn.append("$$$");
                fu.append("$$$");
            }
            fn.append(fromNames.get(i));
            fu.append(fromUrls.get(i));
        }
        vod.put("vod_play_from", fn.toString());
        vod.put("vod_play_url", fu.toString());

        JSONArray arr = new JSONArray();
        arr.put(vod);
        JSONObject result = new JSONObject();
        result.put("list", arr);
        return result.toString();
    }

    /**
     * 从剧集对象里挑一个可播参数串。
     * 结构：play/download/board/screen 各含 480/720/1080 的 param，
     * 优先 1080 的 play，其次 720、480，最后退回 default_param。
     */
    private static String pickParam(JSONObject ep) {
        String[] modes = {"play", "board"};
        String[] reses = {"1080", "720", "480"};
        for (String mode : modes) {
            JSONObject m = ep.optJSONObject(mode);
            if (m == null) continue;
            for (String res : reses) {
                JSONObject r = m.optJSONObject(res);
                if (r == null) continue;
                String p = r.optString("param");
                if (p != null && p.length() > 0) return p;
            }
        }
        String def = ep.optString("default_param");
        return def;
    }

    @Override
    public String searchContent(String key, boolean quick) throws Exception {
        JSONObject body = new JSONObject();
        body.put("keywords", key);
        body.put("order_val", "1");
        JSONObject data = call("/App/Index/findMoreVod", body);
        JSONArray list = data.optJSONArray("list");

        JSONArray videos = new JSONArray();
        if (list != null) {
            for (int i = 0; i < list.length(); i++) {
                JSONObject v = list.optJSONObject(i);
                if (v == null) continue;
                JSONObject o = new JSONObject();
                o.put("vod_id", v.optString("vod_id"));
                o.put("vod_name", v.optString("vod_name"));
                o.put("vod_pic", v.optString("vod_pic"));
                o.put("vod_remarks", v.optString("new_continue"));
                videos.put(o);
            }
        }
        JSONObject result = new JSONObject();
        result.put("list", videos);
        return result.toString();
    }

    @Override
    public String playerContent(String flag, String id, List<String> vipFlags) throws Exception {
        String m3u8 = "";
        try {
            HashMap<String, String> p = parseParam(id);
            JSONObject body = new JSONObject();
            body.put("vod_d_id", p.get("vod_d_id"));
            body.put("vurl_id", p.get("vurl_id"));
            body.put("domain_type", p.get("domain_type") == null ? "8" : p.get("domain_type"));
            body.put("resolution", p.get("resolution") == null ? "1080" : p.get("resolution"));
            body.put("type", p.get("type") == null ? "play" : p.get("type"));

            JSONObject data = call("/App/Resource/VurlDetail/showOne", body);
            m3u8 = data.optString("url");
        } catch (Throwable e) {
            m3u8 = "";
        }

        JSONObject header = new JSONObject();
        header.put("User-Agent", "okhttp/3.12.0");

        JSONObject result = new JSONObject();
        result.put("parse", 0);
        result.put("playUrl", "");
        result.put("url", m3u8);
        result.put("header", header);
        return result.toString();
    }

    /** 把 "a=1&b=2&c=3" 解析成 map */
    private static HashMap<String, String> parseParam(String param) {
        HashMap<String, String> map = new HashMap<String, String>();
        if (param == null) return map;
        String[] parts = param.split("&");
        for (String kv : parts) {
            int idx = kv.indexOf('=');
            if (idx <= 0) continue;
            map.put(kv.substring(0, idx), kv.substring(idx + 1));
        }
        return map;
    }

    // ==================== 协议层 ====================

    /** 带自动重登的业务请求 */
    private static JSONObject call(String path, JSONObject body) throws Exception {
        ensureHost();
        Exception last = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            String base = (attempt == 0) ? sHost : nextHost();
            JSONObject resp;
            try {
                resp = rawPost(base + path, body);
            } catch (Exception e) {
                last = e;   // 网络/域名问题，换域名重试
                continue;
            }
            int code = resp.optInt("code", -1);
            if (code == 200) {
                dlog("call " + path + " ok");
                return decrypt(resp);
            }

            String msg = String.valueOf(resp.opt("msg"));
            dlog("call " + path + " code=" + code + " msg=" + msg);
            boolean needLogin = code == 401 || code == 403
                    || msg.contains("登录") || msg.contains("token") || msg.contains("Token");
            if (needLogin) {
                login();
                last = new Exception("code=" + code + " " + msg);
                continue;
            }
            throw new Exception("接口异常 code=" + code + " " + msg);
        }
        throw (last != null ? last : new Exception("请求失败"));
    }

    private static void ensureHost() {
        if (sHost == null || sHost.length() == 0) sHost = HOSTS[0];
    }

    private static String nextHost() {
        int idx = 0;
        for (int i = 0; i < HOSTS.length; i++) {
            if (HOSTS[i].equals(sHost)) {
                idx = (i + 1) % HOSTS.length;
                break;
            }
        }
        sHost = HOSTS[idx];
        return sHost;
    }

    /** 设备登录，拿到 token */
    private static synchronized void login() throws Exception {
        Exception last = null;
        for (int i = 0; i < HOSTS.length; i++) {
            ensureHost();
            try {
                JSONObject body = new JSONObject();
                body.put("new_key", sDeviceKey);
                body.put("old_key", sOldKey);

                JSONObject resp = rawPost(sHost + "/App/Authentication/Device/signIn", body);
                String raw = resp.toString();
                dlog("login resp(" + raw.length() + "): " + (raw.length() > 260 ? raw.substring(0, 260) : raw));
                int code = resp.optInt("code", -1);
                if (code != 200) {
                    last = new Exception("登录失败 code=" + code + " " + String.valueOf(resp.opt("msg")));
                    nextHost();
                    continue;
                }
                JSONObject data = decrypt(resp);
                String token = data.optString("token");
                if (token == null || token.length() == 0) {
                    last = new Exception("登录返回无 token");
                    nextHost();
                    continue;
                }
                sToken = token;
                saveAuth();
                return;
            } catch (Exception e) {
                last = e;
                nextHost();
            }
        }
        throw (last != null ? last : new Exception("登录失败"));
    }

    /** 一次完整的加密 POST，返回服务端原始 JSON（未解密业务体） */
    private static JSONObject rawPost(String url, JSONObject body) throws Exception {
        // 会话 key/iv：8 随机字节 -> 16 位 hex 字符串（作为 AES 的 ASCII key/iv）
        byte[] rk = randomBytes(8);
        byte[] rv = randomBytes(8);
        String keyHex = hexLower(rk);
        String ivHex = hexLower(rv);

        byte[] keyAscii = keyHex.getBytes("UTF-8");
        byte[] ivAscii = ivHex.getBytes("UTF-8");

        // request_key = hex大写(AES(body))
        String bodyStr = body.toString();
        byte[] encBody = aesCbc(bodyStr.getBytes("UTF-8"), keyAscii, ivAscii, Cipher.ENCRYPT_MODE);
        String requestKey = hexUpper(encBody);

        // keys = base64(RSA({"key":..,"iv":..}))
        JSONObject kv = new JSONObject();
        kv.put("key", keyHex);
        kv.put("iv", ivHex);
        byte[] encKv = rsa(kv.toString().getBytes("UTF-8"), Cipher.ENCRYPT_MODE);
        String keys = Base64.encodeToString(encKv, Base64.NO_WRAP);

        String time = String.valueOf(System.currentTimeMillis() / 1000L);
        String signature = sign("", sToken, "1", requestKey, "1", time, keys);

        StringBuilder form = new StringBuilder();
        form.append("token=").append(urlEncode(sToken));
        form.append("&token_id=");
        form.append("&phone_type=1");
        form.append("&time=").append(time);
        form.append("&phone_model=").append(urlEncode(sPhoneModel));
        form.append("&keys=").append(urlEncode(keys));
        form.append("&request_key=").append(requestKey);
        form.append("&app_id=1");
        form.append("&ad_version=1");
        form.append("&signature=").append(signature);

        String text = httpPost(url, form.toString());
        try {
            return new JSONObject(text);
        } catch (Exception e) {
            throw new Exception("响应非 JSON: " + (text == null ? "null" : text.substring(0, Math.min(200, text.length()))));
        }
    }

    private static String sign(String tokenId, String token, String phoneType,
                               String requestKey, String appId, String time, String keys) throws Exception {
        String raw = "token_id=" + tokenId
                + ",token=" + token
                + ",phone_type=" + phoneType
                + ",request_key=" + requestKey
                + ",app_id=" + appId
                + ",time=" + time
                + ",keys=" + keys
                + SALT;
        return md5(raw).toUpperCase();
    }

    /**
     * 解响应。注意加密字段嵌在 data 里：
     * {"code":200,"msg":"..","data":{"keys":"<base64>","response_key":"<hex>"}}
     * 少数接口直接给明文 data，原样返回。
     */
    private static JSONObject decrypt(JSONObject resp) throws Exception {
        JSONObject data = resp.optJSONObject("data");
        if (data == null) data = resp;

        String keysB64 = data.optString("keys");
        String respKey = data.optString("response_key");
        if (keysB64 == null || keysB64.length() == 0 || respKey == null || respKey.length() == 0) {
            return data;
        }

        byte[] kvPlain = rsa(Base64.decode(keysB64, Base64.DEFAULT), Cipher.DECRYPT_MODE);
        JSONObject kv = new JSONObject(new String(kvPlain, "UTF-8"));
        String keyHex = kv.optString("key");
        String ivHex = kv.optString("iv");

        byte[] plain = aesCbc(hexToBytes(respKey), keyHex.getBytes("UTF-8"), ivHex.getBytes("UTF-8"), Cipher.DECRYPT_MODE);
        return new JSONObject(new String(plain, "UTF-8"));
    }

    // ---------- HTTP ----------
    private static String httpPost(String url, String form) throws Exception {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            // 4.4 默认只开 TLSv1，统一由 Tls12 打开 TLSv1.2 并信任证书（HTTP 自动忽略）
            Tls12.apply(conn);
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(25000);
            conn.setDoOutput(true);
            conn.setRequestProperty("code", API_CODE);
            conn.setRequestProperty("lang", "zh_cn");
            conn.setRequestProperty("Cache-Control", "no-cache");
            conn.setRequestProperty("Version", "2611020");
            conn.setRequestProperty("PackageName", "com.a10f54a602.a81184c924.tfb7cf713a20261215");
            conn.setRequestProperty("Ver", VER);
            conn.setRequestProperty("api-ver", VER);
            conn.setRequestProperty("Referer", url);
            conn.setRequestProperty("User-Agent", "okhttp/3.12.0");
            conn.setRequestProperty("Connection", "Keep-Alive");
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");

            OutputStream os = conn.getOutputStream();
            os.write(form.getBytes("UTF-8"));
            os.flush();
            os.close();

            int rc = conn.getResponseCode();
            InputStream is = rc >= 400 ? conn.getErrorStream() : conn.getInputStream();
            if (is == null) throw new Exception("HTTP " + rc + " 无响应体");
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
            is.close();
            String text = new String(bos.toByteArray(), "UTF-8");
            if (rc >= 400) throw new Exception("HTTP " + rc + " " + text.substring(0, Math.min(160, text.length())));
            return text;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    // ---------- 加密工具 ----------
    private static byte[] aesCbc(byte[] data, byte[] key, byte[] iv, int mode) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cipher.init(mode, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
        return cipher.doFinal(data);
    }

    private static byte[] rsa(byte[] data, int mode) throws Exception {
        KeyFactory kf = KeyFactory.getInstance("RSA");
        Cipher cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding");
        if (mode == Cipher.ENCRYPT_MODE) {
            byte[] der = Base64.decode(RSA_PUB, Base64.DEFAULT);
            cipher.init(mode, kf.generatePublic(new X509EncodedKeySpec(der)));
        } else {
            byte[] der = Base64.decode(RSA_PRIV, Base64.DEFAULT);
            if (sPrivKey == null) sPrivKey = parseRsaPrivate(der);
            cipher.init(mode, sPrivKey);
        }
        return cipher.doFinal(data);
    }

    private static PrivateKey sPrivKey;

    /**
     * 手写 DER 解析 PKCS#8 私钥，取出 RSAPrivateKey 用 RSAPrivateCrtKeySpec 构造。
     * 原因：Android 4.4(Conscrypt) 的 PKCS8EncodedKeySpec 会报
     * "Error parsing private key"，而 CRT 参数方式在所有版本都可用。
     */
    private static synchronized PrivateKey parseRsaPrivate(byte[] pkcs8) throws Exception {
        if (sPrivKey != null) return sPrivKey;
        int[] p = {0};
        readTag(pkcs8, p, 0x30);                 // 外层 SEQUENCE
        readLen(pkcs8, p);
        readTag(pkcs8, p, 0x02);                 // version INTEGER
        int vLen = readLen(pkcs8, p);
        p[0] += vLen;
        readTag(pkcs8, p, 0x30);                 // AlgorithmIdentifier SEQUENCE
        int aLen = readLen(pkcs8, p);
        p[0] += aLen;
        readTag(pkcs8, p, 0x04);                 // OCTET STRING 包着 PKCS#1
        int kLen = readLen(pkcs8, p);
        int start = p[0];

        int[] q = {start};
        readTag(pkcs8, q, 0x30);                 // RSAPrivateKey SEQUENCE
        readLen(pkcs8, q);
        readTag(pkcs8, q, 0x02);                 // version
        int l = readLen(pkcs8, q);
        q[0] += l;

        BigInteger n = readDerInt(pkcs8, q);
        BigInteger e = readDerInt(pkcs8, q);
        BigInteger d = readDerInt(pkcs8, q);
        // 只取 (n,d)：Android 4.4 的 OpenSSL 用 CRT 参数做私钥会在 Cipher.init 时报
        // "RSA routines:OPENSSL_internal:internal error"，非 CRT 方式最稳（数据量小，性能无所谓）。
        sPrivKey = KeyFactory.getInstance("RSA").generatePrivate(new RSAPrivateKeySpec(n, d));
        dlog("parseRsaPrivate ok bits=" + n.bitLength());
        return sPrivKey;
    }

    private static void readTag(byte[] b, int[] p, int tag) throws Exception {
        if (p[0] >= b.length || (b[p[0]] & 0xFF) != tag) {
            throw new Exception("DER tag mismatch: expect 0x" + Integer.toHexString(tag)
                    + " got 0x" + Integer.toHexString(b[p[0]] & 0xFF));
        }
        p[0]++;
    }

    private static int readLen(byte[] b, int[] p) {
        int len = b[p[0]++] & 0xFF;
        if ((len & 0x80) != 0) {
            int n = len & 0x7F;
            len = 0;
            for (int i = 0; i < n; i++) len = (len << 8) | (b[p[0]++] & 0xFF);
        }
        return len;
    }

    private static BigInteger readDerInt(byte[] b, int[] p) throws Exception {
        readTag(b, p, 0x02);
        int len = readLen(b, p);
        byte[] v = new byte[len];
        System.arraycopy(b, p[0], v, 0, len);
        p[0] += len;
        return new BigInteger(v);
    }

    private static String md5(String s) throws Exception {
        MessageDigest md = MessageDigest.getInstance("MD5");
        byte[] out = md.digest(s.getBytes("UTF-8"));
        return hexLower(out);
    }

    private static byte[] randomBytes(int n) {
        byte[] b = new byte[n];
        new SecureRandom().nextBytes(b);
        return b;
    }

    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private static String hexLower(byte[] b) {
        char[] out = new char[b.length * 2];
        for (int i = 0; i < b.length; i++) {
            int v = b[i] & 0xFF;
            out[i * 2] = HEX[v >>> 4];
            out[i * 2 + 1] = HEX[v & 0x0F];
        }
        return new String(out);
    }

    private static String hexUpper(byte[] b) {
        return hexLower(b).toUpperCase();
    }

    private static byte[] hexToBytes(String s) {
        int len = s.length() / 2;
        byte[] out = new byte[len];
        for (int i = 0; i < len; i++) {
            out[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }

    private static String urlEncode(String s) {
        try {
            return URLEncoder.encode(s == null ? "" : s, "UTF-8");
        } catch (Exception e) {
            return s == null ? "" : s;
        }
    }
}
