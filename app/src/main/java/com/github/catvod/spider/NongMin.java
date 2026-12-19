package com.github.catvod.spider;

import android.text.TextUtils;
import android.util.Base64;

import com.github.catvod.crawler.Spider;
import com.github.catvod.net.OkHttp;
import com.github.catvod.net.OkResult;

import org.json.JSONArray;
import org.json.JSONObject;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class NongMin extends Spider {

    private String host = "https://vip.wwgz.cn:5200";
    private Map<String, String> headers;
    private Map<String, List<Map<String, Object>>> cateConfig;

    @Override
    public void init(android.content.Context context, String extend) throws Exception {
        headers = new HashMap<>();
        headers.put("User-Agent", "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36");
        headers.put("Referer", host + "/");
        headers.put("Accept", "text/html");

        // 分类配置（与 Python 一致）
        cateConfig = new LinkedHashMap<>();
        String[][] categories = {
                {"12", "国产剧"}, {"4", "动漫"}, {"1", "电影"},
                {"2", "电视剧"}, {"3", "综艺"}, {"26", "短剧"}
        };
        for (String[] cat : categories) {
            List<Map<String, Object>> filters = new ArrayList<>();
            Map<String, Object> filter = new LinkedHashMap<>();
            filter.put("key", "cateId");
            filter.put("name", "类型");
            List<Map<String, String>> values = new ArrayList<>();
            Map<String, String> value = new LinkedHashMap<>();
            value.put("n", cat[1]);
            value.put("v", cat[0]);
            values.add(value);
            filter.put("value", values);
            filters.add(filter);
            cateConfig.put(cat[0], filters);
        }
    }

    @Override
    public String homeContent(boolean filter) throws Exception {
        JSONObject result = new JSONObject();

        // 分类列表
        JSONArray classes = new JSONArray();
        String[][] classData = {
                {"12", "国产剧"}, {"4", "动漫"}, {"1", "电影"},
                {"2", "电视剧"}, {"3", "综艺"}, {"26", "短剧"}
        };
        for (String[] cls : classData) {
            JSONObject item = new JSONObject();
            item.put("type_name", cls[1]);
            item.put("type_id", cls[0]);
            classes.put(item);
        }
        result.put("class", classes);
        result.put("filters", new JSONObject(cateConfig));

        // 获取首页列表
        JSONArray videos = new JSONArray();
        try {
            String html = OkHttp.string(host, headers);  // 返回 String
            Document doc = Jsoup.parse(html);
            Elements items = doc.select(".globalPicList li:has(img)");
            List<String> seenIds = new ArrayList<>();
            for (Element item : items) {
                Element aTag = item.selectFirst("a");
                if (aTag == null) continue;
                String vodId = host + aTag.attr("href");
                if (seenIds.contains(vodId)) continue;
                seenIds.add(vodId);

                Element img = item.selectFirst("img");
                String picUrl = "";
                if (img != null) {
                    picUrl = img.attr("data-echo");
                    if (TextUtils.isEmpty(picUrl)) picUrl = img.attr("data-src");
                    if (TextUtils.isEmpty(picUrl)) picUrl = img.attr("src");
                }
                if (!TextUtils.isEmpty(picUrl) && picUrl.contains("pic.lzzypic.com")) {
                    picUrl = picUrl.replace("https://pic.lzzypic.com", "https://img.lzzyimg.com");
                }

                Element title = item.selectFirst(".sTit");
                Element remark = item.selectFirst(".sBottom");

                JSONObject vod = new JSONObject();
                vod.put("vod_id", vodId);
                vod.put("vod_name", title != null ? title.text() : "");
                vod.put("vod_pic", picUrl);
                vod.put("vod_remarks", remark != null ? remark.text() : "");
                videos.put(vod);
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        result.put("list", videos);
        return result.toString();
    }

    @Override
    public String categoryContent(String tid, String pg, boolean filter, HashMap<String, String> extend) throws Exception {
        JSONObject result = new JSONObject();
        JSONArray videos = new JSONArray();

        try {
            String url;
            if ("4-dm".equals(tid)) {
                url = "https://www.wwgz.cn/vod-list-id-4-pg-" + pg + "-order--by-hits-class-0-year-0-letter--area-大陆-lang-.html";
            } else {
                url = host + "/vod-list-id-" + tid + "-pg-" + pg + ".html";
            }

            String html = OkHttp.string(url, headers);  // 返回 String
            Document doc = Jsoup.parse(html);
            Elements items = doc.select(".globalPicList li");
            for (Element item : items) {
                Element aTag = item.selectFirst("a");
                if (aTag == null) continue;

                Element img = item.selectFirst("img");
                String picUrl = "";
                if (img != null) {
                    picUrl = img.attr("data-echo");
                    if (TextUtils.isEmpty(picUrl)) picUrl = img.attr("data-src");
                    if (TextUtils.isEmpty(picUrl)) picUrl = img.attr("src");
                }
                if (!TextUtils.isEmpty(picUrl) && picUrl.contains("pic.lzzypic.com")) {
                    picUrl = picUrl.replace("https://pic.lzzypic.com", "https://img.lzzyimg.com");
                }

                Element title = item.selectFirst(".sTit");
                Element remark = item.selectFirst(".sBottom");

                JSONObject vod = new JSONObject();
                vod.put("vod_id", host + aTag.attr("href"));
                vod.put("vod_name", title != null ? title.text() : "");
                vod.put("vod_pic", picUrl);
                vod.put("vod_remarks", remark != null ? remark.text() : "");
                videos.put(vod);
            }
        } catch (Exception e) {
            e.printStackTrace();
        }

        result.put("list", videos);
        result.put("page", Integer.parseInt(pg));
        result.put("pagecount", 9999);
        result.put("limit", 90);
        result.put("total", 999999);
        return result.toString();
    }

    @Override
    public String detailContent(List<String> ids) throws Exception {
        JSONObject result = new JSONObject();
        JSONArray list = new JSONArray();

        try {
            String url = ids.get(0);
            String html = OkHttp.string(url, headers);  // 返回 String
            Document doc = Jsoup.parse(html);

            List<String> playFrom = new ArrayList<>();
            List<String> playUrls = new ArrayList<>();

            Element tabBox = doc.selectFirst("#leftTabBox");
            if (tabBox != null) {
                Elements numLists = tabBox.select(".numList");

                // 线路名只能取 .hd 里的标题 li。
                // 注意：不能用 tabBox.select("ul li")，那会把每个 .numList 下的集数 li 也当成线路，
                // 导致 play_from 条目数远多于 play_url，界面集数错位成 第01集/2/3/第02集/5/6…
                Elements tabs = tabBox.select(".hd > ul > li");

                for (int i = 0; i < numLists.size(); i++) {
                    String fromName = i < tabs.size() ? tabs.get(i).text().trim() : "";
                    if (TextUtils.isEmpty(fromName)) fromName = numLists.get(i).id();
                    if (TextUtils.isEmpty(fromName)) fromName = "线路" + (i + 1);
                    playFrom.add(fromName);

                    Elements liItems = numLists.get(i).select("li");
                    List<String> episodes = new ArrayList<>();
                    // 站内集数是倒序，反转成正序
                    for (int j = liItems.size() - 1; j >= 0; j--) {
                        Element aTag = liItems.get(j).selectFirst("a");
                        if (aTag == null) continue;
                        // id 尾部附带集名（用 | 分隔；不能用 #，那是剧集分隔符，会把一集拆成三条）
                        String epName = aTag.text().trim();
                        episodes.add(epName + "$" + host + aTag.attr("href") + "|" + epName);
                    }
                    playUrls.add(TextUtils.join("#", episodes));
                }
            }

            Element h1 = doc.selectFirst("h1 a");
            Element year = doc.selectFirst("span:contains(年代：)");
            Element actor = doc.selectFirst(".sDes:contains(主演:)");
            Element content = doc.selectFirst(".detail-con p");

            JSONObject vod = new JSONObject();
            vod.put("vod_name", h1 != null ? h1.text() : "");
            vod.put("vod_year", year != null ? year.text().replace("年代：", "").trim() : "");
            vod.put("vod_area", "");
            vod.put("vod_actor", actor != null ? actor.text().replace("主演:", "").trim() : "");
            vod.put("vod_director", "");
            vod.put("vod_content", content != null ? content.text().replace("简介:", "").trim() : "");
            vod.put("vod_play_from", TextUtils.join("$$$", playFrom));
            vod.put("vod_play_url", TextUtils.join("$$$", playUrls));

            list.put(vod);
        } catch (Exception e) {
            e.printStackTrace();
        }

        result.put("list", list);
        return result.toString();
    }

    // 宿主搜索走的是两参数版本，必须重写；否则落到 Spider 基类默认实现，永远返回空
    @Override
    public String searchContent(String key, boolean quick) throws Exception {
        return searchContent(key, quick, "1");
    }

    @Override
    public String searchContent(String key, boolean quick, String pg) throws Exception {
        JSONObject result = new JSONObject();
        JSONArray videos = new JSONArray();

        // 1) 站点自带搜索（模板正常时最准）
        try {
            String url = host + "/index.php?m=vod-search";
            Map<String, String> data = new HashMap<>();
            data.put("wd", key);

            // POST 请求返回 OkResult
            OkResult okResult = OkHttp.post(url, data, headers);
            if (okResult.getCode() == 200) {
                String html = okResult.getBody();
                // 站方 wap3 模板丢了 vod_search.html，异常时只回一行"缺少文件：…"，不能用
                if (!TextUtils.isEmpty(html) && html.contains("data_list")) {
                    Document doc = Jsoup.parse(html);
                    Elements items = doc.select("#data_list li");
                    for (Element item : items) {
                        Element aTag = item.selectFirst("a");
                        if (aTag == null) continue;

                        Element img = item.selectFirst(".lazyload");
                        String picUrl = img != null ? img.attr("data-src") : "";
                        if (!TextUtils.isEmpty(picUrl) && picUrl.contains("pic.lzzypic.com")) {
                            picUrl = picUrl.replace("https://pic.lzzypic.com", "https://img.lzzyimg.com");
                        }

                        Element title = item.selectFirst(".sTit");
                        Elements des = item.select(".sDes");
                        String remark = des.size() > 0 ? des.last().text() : "";

                        JSONObject vod = new JSONObject();
                        vod.put("vod_id", host + aTag.attr("href"));
                        vod.put("vod_name", title != null ? title.text() : "");
                        vod.put("vod_pic", picUrl);
                        vod.put("vod_remarks", remark);
                        videos.put(vod);
                    }
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }

        // 2) 兜底：站点搜索已坏时，抓全站索引页 /vod-map.html + 首页，本地按片名过滤
        if (videos.length() == 0) {
            List<String> seen = new ArrayList<>();
            Map<String, JSONObject> hits = new LinkedHashMap<>();
            try {
                Document mapDoc = Jsoup.parse(OkHttp.string(host + "/vod-map.html", headers));
                for (Element li : mapDoc.select("div.map li")) {
                    Element a = li.selectFirst("a");
                    if (a == null) continue;
                    String name = a.text().trim();
                    String href = a.attr("href");
                    if (name.isEmpty() || !href.contains("/vod-detail-id-")) continue;
                    if (!name.toLowerCase().contains(key.toLowerCase())) continue;
                    if (seen.contains(href)) continue;
                    seen.add(href);
                    Element span = li.selectFirst("span");
                    JSONObject vod = new JSONObject();
                    vod.put("vod_id", host + href);
                    vod.put("vod_name", name);
                    vod.put("vod_pic", "");
                    vod.put("vod_remarks", span != null ? span.text().trim() : "");
                    hits.put(href, vod);
                }
            } catch (Exception e) {
                e.printStackTrace();
            }
            try {
                // 索引页只收了一部分老片，再抓各分类第一页补上最新内容
                String[] listUrls = {
                        host + "/vod-list-id-1-pg-1.html",   // 电影
                        host + "/vod-list-id-2-pg-1.html",   // 电视剧
                        host + "/vod-list-id-12-pg-1.html",  // 国产剧
                        host + "/vod-list-id-3-pg-1.html",   // 综艺
                        host + "/vod-list-id-4-pg-1.html",   // 动漫
                        host + "/vod-list-id-26-pg-1.html"   // 短剧
                };
                for (String listUrl : listUrls) {
                    try {
                        Document listDoc = Jsoup.parse(OkHttp.string(listUrl, headers));
                        for (Element item : listDoc.select(".globalPicList li")) {
                            Element a = item.selectFirst("a");
                            Element title = item.selectFirst(".sTit");
                            if (a == null || title == null) continue;
                            String href = a.attr("href");
                            if (!href.contains("/vod-detail-id-")) continue;
                            String name = title.text().trim();
                            if (!name.toLowerCase().contains(key.toLowerCase())) continue;

                            Element img = item.selectFirst("img");
                            String picUrl = "";
                            if (img != null) {
                                picUrl = img.attr("data-echo");
                                if (TextUtils.isEmpty(picUrl)) picUrl = img.attr("data-src");
                                if (TextUtils.isEmpty(picUrl)) picUrl = img.attr("src");
                            }
                            // 索引页没封面的，用分类页的海报补上
                            if (hits.containsKey(href)) {
                                JSONObject exist = hits.get(href);
                                if (TextUtils.isEmpty(exist.optString("vod_pic")) && !TextUtils.isEmpty(picUrl)) {
                                    exist.put("vod_pic", picUrl);
                                }
                                continue;
                            }
                            seen.add(href);
                            Element remark = item.selectFirst(".sBottom");

                            JSONObject vod = new JSONObject();
                            vod.put("vod_id", host + href);
                            vod.put("vod_name", name);
                            vod.put("vod_pic", picUrl);
                            vod.put("vod_remarks", remark != null ? remark.text() : "");
                            hits.put(href, vod);
                        }
                    } catch (Exception ignored) {
                    }
                }
            } catch (Exception e) {
                e.printStackTrace();
            }

            for (JSONObject vod : hits.values()) {
                videos.put(vod);
            }
        }
        result.put("list", videos);
        result.put("page", 1);
        return result.toString();
    }

    @Override
    public String playerContent(String flag, String id, List<String> vipFlags) throws Exception {
        JSONObject result = new JSONObject();

        try {
            // 播放页直接解析：站点在播放页内嵌 var mac_url='集名$直链'，不需要嗅探
            // （旧逻辑走 parse=1 让播放器 WebView 嗅探，Android 4.4 的 WebView 嗅探不到，只能拿到"保护正版"占位片）
            if (id != null && id.contains("/vod-play-id-")) {
                // detail 里 id 形如：播放页URL|集名
                String pageUrl = id;
                String epName = "";
                int sep = id.indexOf('|');
                if (sep > 0) {
                    pageUrl = id.substring(0, sep);
                    epName = id.substring(sep + 1).trim();
                }
                Map<String, String> playHeaders = new HashMap<>(headers);
                playHeaders.put("Referer", host + "/");
                String playHtml = OkHttp.string(pageUrl, playHeaders);
                String playUrl = parseMacUrl(playHtml, epName, pageUrl);
                if (!TextUtils.isEmpty(playUrl)) {
                    result.put("parse", 0);
                    result.put("url", playUrl);
                    result.put("header", new JSONObject(playHeaders));
                    return result.toString();
                }
            }

            if (id.contains("@")) {
                String[] parts = id.split("@");
                if (parts[0].isEmpty()) {
                    throw new Exception("未找到播放地址");
                }

                // 获取 JS 文件
                String jsUrl = host + "/player/" + parts[0] + ".js";
                String jsData = OkHttp.string(jsUrl, headers);  // 返回 String
                Matcher matcher = Pattern.compile("http.*?url=").matcher(jsData);
                if (!matcher.find()) {
                    throw new Exception("未找到解析地址");
                }
                String jxurl = matcher.group();

                // 获取播放数据
                String data = OkHttp.string(jxurl + parts[1], headers);  // 返回 String
                Matcher urlMatcher = Pattern.compile("http.*?url=").matcher(data);

                if (urlMatcher.find()) {
                    // 多条线路
                    JSONArray urlArr = new JSONArray();
                    int i = 1;
                    do {
                        String x = urlMatcher.group();
                        JSONObject js = new JSONObject();
                        js.put("jx", x);
                        js.put("id", parts[1]);
                        String purl = getProxyUrl() + "&wdict=" + e64(js.toString());
                        urlArr.put("线路" + i);
                        urlArr.put(purl);
                        i++;
                    } while (urlMatcher.find());
                    result.put("url", urlArr);
                } else {
                    // 单条线路
                    Matcher singleMatcher = Pattern.compile("url='(.*?)'").matcher(data);
                    if (singleMatcher.find()) {
                        result.put("url", singleMatcher.group(1));
                    } else {
                        throw new Exception("未找到播放地址");
                    }
                }
                result.put("parse", 0);
            } else {
                result.put("parse", 1);
                result.put("url", id);
            }
            result.put("header", new JSONObject(headers));
        } catch (Exception e) {
            e.printStackTrace();
            result.put("parse", 1);
            result.put("url", id);
            result.put("header", new JSONObject(headers));
        }

        return result.toString();
    }

    @Override
    public Object[] proxyLocal(Map<String, String> params) throws Exception {
        try {
            String wdictJson = d64(params.get("wdict"));
            JSONObject wdict = new JSONObject(wdictJson);
            String url = wdict.getString("jx") + wdict.getString("id");
            String html = OkHttp.string(url, headers);  // 返回 String
            Document doc = Jsoup.parse(html);
            Elements scripts = doc.select("script");
            String scriptText = scripts.last() != null ? scripts.last().html() : "";
            Matcher matcher = Pattern.compile("src=\"(.*?)\"").matcher(scriptText);
            if (matcher.find()) {
                String location = matcher.group(1);
                Map<String, String> redirectHeaders = new HashMap<>();
                redirectHeaders.put("Location", location);
                return new Object[]{302, "text/html", null, redirectHeaders};
            }
            return new Object[]{500, "text/plain", "未找到跳转地址".getBytes()};
        } catch (Exception e) {
            e.printStackTrace();
            return new Object[]{500, "text/plain", e.getMessage().getBytes()};
        }
    }

    /**
     * 从播放页 HTML 中取直链。
     * 关键点：mac_url 里是"整季所有集"用 # 拼接，且每一集页面拿到的都是同一串，
     * 所以必须按集名（优先）或 -num-N 序号挑出当前这一集，不能取第一条。
     * 形如：mac_url='第01集$https://a/index.m3u8#第02集$https://b/index.m3u8'
     */
    private String parseMacUrl(String html, String epName, String pageUrl) {
        if (TextUtils.isEmpty(html)) return "";
        Matcher m = Pattern.compile("mac_url\\s*=\\s*'([^']*)'").matcher(html);
        if (!m.find()) {
            m = Pattern.compile("mac_url\\s*=\\s*\"([^\"]*)\"").matcher(html);
            if (!m.find()) return "";
        }
        String raw = m.group(1).trim();
        if (raw.isEmpty()) return "";

        List<String> names = new ArrayList<>();
        List<String> urls = new ArrayList<>();
        for (String item : raw.split("#")) {
            item = item.trim();
            if (item.isEmpty()) continue;
            int idx = item.indexOf('$');
            String name = idx >= 0 ? item.substring(0, idx).trim() : "";
            String u = idx >= 0 ? item.substring(idx + 1) : item;
            u = u.replace("&amp;", "&").trim();
            if (u.isEmpty()) continue;
            if (u.startsWith("//")) u = "https:" + u;
            else if (u.startsWith("/")) u = host + u;
            if (!u.startsWith("http")) continue;
            names.add(name);
            urls.add(u);
        }
        if (urls.isEmpty()) return "";
        if (urls.size() == 1) return urls.get(0);

        // 1) 按集名精确匹配
        if (!TextUtils.isEmpty(epName)) {
            for (int i = 0; i < names.size(); i++) {
                if (epName.equals(names.get(i))) return urls.get(i);
            }
            for (int i = 0; i < names.size(); i++) {
                String n = names.get(i);
                if (!n.isEmpty() && (n.endsWith(epName) || n.contains(epName) || epName.contains(n))) return urls.get(i);
            }
        }
        // 2) 按播放页 URL 里的 -num-N 序号（1 起）
        Matcher numMatcher = Pattern.compile("-num-(\\d+)\\.html").matcher(pageUrl == null ? "" : pageUrl);
        if (numMatcher.find()) {
            try {
                int num = Integer.parseInt(numMatcher.group(1));
                if (num >= 1 && num <= urls.size()) return urls.get(num - 1);
            } catch (Exception ignored) {
            }
        }
        return urls.get(0);
    }

    // ========== 工具方法 ==========
    private String e64(String text) {
        return Base64.encodeToString(text.getBytes(), Base64.NO_WRAP);
    }

    private String d64(String encodedText) {
        return new String(Base64.decode(encodedText, Base64.NO_WRAP));
    }

    private String getProxyUrl() {
        return "http://127.0.0.1:9978/proxy?do=local";
    }

    @Override
    public boolean isVideoFormat(String url) throws Exception {
        return url != null && (url.endsWith(".m3u8") || url.endsWith(".mp4") || url.endsWith(".ts"));
    }

    @Override
    public void destroy() {
    }
}