# CatVodSpider

Java 爬虫源仓库。编译产物是一个 `custom_spider.jar`，由宿主加载后按站点配置反射实例化各个源。

- 目标设备：**Android 4.4 及以上**（`minSdk 17`，目前最低实测到 Hi3798MV300 / API 19 / Dalvik）


本文件写的是**仓库结构 + 写源规范**。

---

## 一、三分钟上手

```bat
:: 编译 APK → 抽 dex → 抽 spider 包 → 重打包 jar
build.bat
```

产物：

| 文件 | 说明 |
|---|---|
| `jar/custom_spider.jar` | 爬虫 jar，约 480 KB |
| `jar/custom_spider.jar.md5` | 对应 md5 |

把 md5 填进 `ysyuan.json` 首行（宿主靠 md5 判断要不要重新下载）：

```json
"spider": "./jar/custom_spider.jar;md5;82bd111af2d67f8883b30cd50f9f7d4a"
```

装机验证：

```bat
adb push jar\custom_spider.jar /sdcard/
adb shell am force-stop com.github.tvbox.osc.xhystv
adb shell monkey -p com.github.tvbox.osc.xhystv -c android.intent.category.LAUNCHER 1
```

> `am force-stop` 不能省。宿主会把 jar 缓存到 `files/csp/<md5>.jar`，不重启进程就一直用旧的。

---

## 二、仓库目录

```
CatVodSpider/
├── app/                      Android 工程（也是 jar 的唯一来源）
│   ├── build.gradle          依赖与 R8 配置
│   ├── proguard-rules.pro    混淆规则（写源前建议读一遍）
│   └── src/main/java/com/github/catvod/
├── jar/
│   ├── genJar.bat            APK → custom_spider.jar 的转换脚本
│   ├── spider.jar/           apktool 工程（空壳，只有 AndroidManifest）
│   ├── js/                   3 个手写 JS 源脚本（不参与打包，部署时放站点目录）
│   ├── 3rd/                  baksmali / apktool / oss 等工具
│   └── custom_spider.jar     产物
├── json/                     各类配置：XPath 规则、直播源、index 等
├── py/                       Python 源，264 个（`y/` 下 113 个是成人源）
├── tools/                    在线调试用的小程序（见下文）
├── ysyuan.json               主配置：站点表 / 解析 / 直播 / 嗅探规则
├── build.bat                 一键构建
└── Guazi逆向记录.md          瓜子影视加固壳脱壳与协议复现记录
```

`tools/` 里是几个独立的 `main()` 程序，用来在 PC 上直接跑某个源的接口、把返回 JSON 打出来，比装到盒子上试快得多：

```
DiDuanTest.java  MaiTianTest.java  ReBoDeviceTest.java
NongMinSearchTest.java  NongMinSearchDump.java
NongMinDetailDump.java  NongMinFallbackDump.java
```

---

## 三、代码分层

`app/src/main/java/com/github/catvod/` 下 9 个包，共 141 个 java 文件：

| 包 | 文件数 | 职责 | 是否进 jar |
|---|---|---|---|
| `crawler` | 2 | `Spider` 抽象基类、`SpiderDebug` | **否**，宿主提供 |
| `spider` | 70 | 各站点源实现 + 公共工具（`Tls12`/`Init`） | **是** |
| `bean` | 47 | `Result`/`Vod`/`Class`/`Filter`/`Sub` 及 8 个子包 | 否，但被 R8 折叠进 jar |
| `utils` | 14 | `Util`/`Json`/`Path`/`Prefers`/`QRCode` 等 | 否，但被 R8 折叠进 jar |
| `net` | 4 | `OkHttp`/`OkRequest`/`OkResult`/`SSLCompat` | 否，但被 R8 折叠进 jar |
| `api` | 1 | `AliYun`（阿里云盘完整实现） | 否，但被 R8 折叠进 jar |
| `js` | 1 | `Method`，给 JS 源暴露的 `showToast` | **是** |
| `ui` | 1 | `ScrollTextView` 跑马灯 | 否 |
| `debug` | 1 | `MainActivity`，工程自测入口 | 否 |

### 3.1 为什么 jar 里有 1028 个类，源码只有 70 个文件

`proguard-rules.pro` 第 2 行：

```
-flattenpackagehierarchy com.github.catvod.spider.merge
```

R8 会**把没有被 keep 的类全部折叠**，实测结果是直接平铺进 `com.github.catvod.spider` 包，并且用 1～3 字符的类名（`a`、`b0`、`c1`…）替换原名。于是：

| 项目 | 数量 |
|---|---|
| jar 内 `com/github/catvod/spider/*` 类 | 1027 |
| 其中源码里的源类 | 70（全部存在，未丢） |
| 其中源类的内部类（`DiDuan$1`、`Tls12$Impl`…） | 约 30 |
| 其余为 R8 折叠进来的依赖类 | 约 920 |

`genJar.bat` 是**整个目录搬走**的：

```
move Smali_classes\com\github\catvod\spider  spider.jar\smali\com\github\catvod\
```

所以那些被折叠的 `bean` / `utils` / `net` / `jsoup` 依赖，跟着 `spider` 包一起进了 jar。

**结论：jar 是自包含的。** 写源时 `import com.github.catvod.bean.Result`、`import org.jsoup.Jsoup`、`import com.github.catvod.net.OkHttp` 都可以放心用——编译期它们在源码里，运行期它们在 jar 里（只是名字被改了，你自己看不见而已）。

### 3.2 运行时到底谁提供什么

反编译宿主 APK 实测，宿主里 `com.github.catvod.*` 只有 18 个类：

```
crawler/JarLoader、JsLoader、pyLoader、Spider、SpiderApi、SpiderDebug、
        SpiderNull、ProtectedInitJar(+Dex/Whitelist)、js/Global、js/local
net/OkDns、net/OkHttp
Proxy
spider/Init
```

据此得到一张清晰的供给表：

| 依赖 | 谁提供 | 说明 |
|---|---|---|
| `com.github.catvod.crawler.Spider` | **宿主** | 源类的父类，jar 里不含 |
| `com.github.catvod.crawler.SpiderDebug` | **宿主** | 日志门面 |
| `bean.*` / `utils.*` / `net.*` / `api.*` / `org.jsoup` | **jar 内**（R8 改名） | 源码里正常 import |
| `com.google.gson` | **宿主** | 被 `-keep`，未折叠 |
| `okhttp3` / `okio` | **宿主** | 被 `-keep`，未折叠 |
| `com.whl.quickjs` / `com.google.zxing` / `androidx` | **宿主** | 同上 |
| `org.json`、`java.*`、`javax.crypto`、`android.*` | **系统** | 随便用 |

验证方式（对着 `jar/custom_spider.jar` 里的 dex 数引用次数）：

| 引用 | 次数 | 含义 |
|---|---|---|
| `Lcom/github/catvod/bean/` | 0 | 已被折叠改名 |
| `Lcom/github/catvod/utils/` | 0 | 同上 |
| `Lcom/github/catvod/net/` | 0 | 同上 |
| `Lorg/jsoup/` | 0 | 同上 |
| `Lcom/github/catvod/crawler/` | 191 | 保留原名，靠宿主 |
| `Lcom/google/gson/` | 731 | 保留原名，靠宿主 |
| `Lokhttp3/` | 224 | 保留原名，靠宿主 |

> ⚠️ **注意**：宿主里那个 `OkHttp` 和仓库里 `net/OkHttp.java` **方法签名完全不同**（宿主是 `string(String)` / `string(String,Map)` / `newCall(...)`，仓库版有 `post(url, params, header)` 等）。这不影响本项目——jar 内的源调用的是被折叠改名后的自己那份，不会碰到宿主那个。但如果哪天要在源里直接 `import com.github.catvod.net.OkHttp` 又恰好被排除在折叠外，就会踩这个坑。

### 3.3 `csp_Xxx` 是怎么变成类名的

`JarLoader` 里的常量：

```
"csp_"                        → 前缀
"com.github.catvod.spider."   → 包名
```

拼接规则：`"com.github.catvod.spider." + api.substring(4)`。

所以配置里写 `"api": "csp_Guazi"`，宿主就去找 `com.github.catvod.spider.Guazi`。**类名必须和 `csp_` 后面的部分完全一致，大小写敏感。**

---

## 四、Spider 接口

`crawler/Spider.java`，所有源继承它。除 `init` 外全部返回 **JSON 字符串**（宿主自己解析，不认对象）。

```java
public void    init(Context context)                                    {}
public void    init(Context context, String extend)                     {}  // extend = 配置里的 "ext" 字段
public String  homeContent(boolean filter)                              {}
public String  homeVideoContent()                                       {}
public String  categoryContent(String tid, String pg,
                               boolean filter, HashMap<String,String> extend) {}
public String  detailContent(List<String> ids)                          {}
public String  searchContent(String key, boolean quick)                 {}
public String  searchContent(String key, boolean quick, String pg)      {}
public String  playerContent(String flag, String id, List<String> vipFlags) {}
public boolean manualVideoCheck()                                       {}
public boolean isVideoFormat(String url)                                {}
public Object[] proxyLocal(Map<String,String> params)                   {}
public void    destroy()                                                {}
```

宿主版本的基类还多几个方法（`action`、`liveContent`、`initApi`、`cancelByTag`、`proxy`），本项目用不到，重写时忽略即可。

### 4.1 各方法返回结构

**homeContent** —— 首页分类 + 筛选 + 推荐

```json
{
  "class":   [{"type_id":"1","type_name":"电影"},{"type_id":"2","type_name":"电视剧"}],
  "filters": {"1":[{"key":"area","name":"地区","value":[{"n":"全部","v":""},{"n":"大陆","v":"大陆"}]}]},
  "list":    [{"vod_id":"123","vod_name":"片名","vod_pic":"url","vod_remarks":"更新至08"}]
}
```

`filters` 的 key 是 `type_id`；点击筛选后宿主把这些值塞进 `categoryContent` 的 `extend`（HashMap<String,String>）。

**categoryContent** —— 分类列表，必须带分页

```json
{"page":1,"pagecount":20,"limit":30,"total":600,
 "list":[{"vod_id":"123","vod_name":"片名","vod_pic":"url","vod_remarks":"全40集"}]}
```

**detailContent** —— 详情 + 线路 + 剧集

```json
{"list":[{
  "vod_id":"123","vod_name":"片名","vod_pic":"url",
  "vod_year":"2025","vod_area":"大陆","vod_actor":"…","vod_director":"…",
  "vod_content":"简介",
  "vod_play_from":"线路A$$$线路B",
  "vod_play_url":"第01集$http://a/1.m3u8#第02集$http://a/2.m3u8$$$第01集$http://b/1.m3u8"
}]}
```

分隔符是这里最容易写错的地方：

| 分隔符 | 层级 |
|---|---|
| `$$$` | 线路之间 |
| `#` | 同一线路内，集与集之间 |
| `$` | 集名与播放地址之间 |

线路数必须和 `vod_play_from` 的项数一致，否则宿主会串线路。

**searchContent** —— 同 category，`list` 即可

**playerContent** —— 单集播放

```json
{"parse":0,"url":"http://xxx/index.m3u8","header":{"User-Agent":"…"},"format":"application/x-mpegURL"}
```

`parse` 的取值含义：

| 值 | 含义 |
|---|---|
| `0` | 直链，播放器直接放 |
| `1` | 交给 `parses` 列表里的解析器 |
| 配合 `jx:1` | 走嗅探 |

另外 `subs` 挂字幕、`danmaku` 挂弹幕、`dash()`/`m3u8()`/`octet()` 是 `format` 的快捷写法。

### 4.2 bean 速查

```java
// 分类
new Class("1", "电影")
new Class("1", "电影", "type_flag")

// 卡片
new Vod("123", "片名", "封面url")
new Vod("123", "片名", "封面url", "更新至08")

// 筛选
new Filter("area", "地区", Arrays.asList(
    new Filter.Value("全部", ""),
    new Filter.Value("大陆", "大陆")))

// 拼装返回
Result.string(classes, list)                    // 首页
Result.string(classes, list, filters)           // 首页带筛选
Result.string(page, pagecount, limit, total, list)  // 分类
Result.string(vod)                              // 详情
Result.get().url(url).string()                  // 播放，直链
Result.get().parse(0).url(url).header(map).string()
Result.error("出错了")
```

`Result` / `Vod` / `Class` / `Filter` 每个字段都带 `@SerializedName`，这是必须的——R8 会把字段名混淆成 `a`、`b`，没有注解的话序列化出来的 JSON 键名就是错的。

---

## 五、写一个新源

### 5.1 位置与命名

```
app/src/main/java/com/github/catvod/spider/Xxx.java
```

类名 `Xxx`，配置里写 `"api": "csp_Xxx"`。

### 5.2 推荐骨架

```java
package com.github.catvod.spider;

import com.github.catvod.bean.Class;
import com.github.catvod.bean.Filter;
import com.github.catvod.bean.Result;
import com.github.catvod.bean.Vod;
import com.github.catvod.crawler.Spider;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.net.OkHttp;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;

public class Demo extends Spider {

    private static final String HOST = "https://example.com";

    @Override
    public String homeContent(boolean filter) {
        List<Class> classes = Arrays.asList(
                new Class("1", "电影"),
                new Class("2", "电视剧"));

        LinkedHashMap<String, List<Filter>> filters = new LinkedHashMap<>();
        filters.put("1", Arrays.asList(
                new Filter("area", "地区", Arrays.asList(
                        new Filter.Value("全部", ""),
                        new Filter.Value("大陆", "大陆")))));

        List<Vod> list = new ArrayList<>();
        // 首页推荐可留空，宿主只显示分类

        return Result.string(classes, list, filters);
    }

    @Override
    public String categoryContent(String tid, String pg, boolean filter, HashMap<String, String> extend) {
        String area = extend != null && extend.containsKey("area") ? extend.get("area") : "";
        String url = HOST + "/list/" + tid + "/" + pg + ".html?area=" + area;

        List<Vod> list = new ArrayList<>();
        try {
            String html = OkHttp.string(url);
            // 解析 html，往 list 里塞 Vod
        } catch (Exception e) {
            SpiderDebug.log(e);
        }

        return Result.string(Integer.parseInt(pg), 99, 30, 2970, list);
    }

    @Override
    public String detailContent(List<String> ids) {
        Vod vod = new Vod(ids.get(0), "", "");
        try {
            String html = OkHttp.string(HOST + "/detail/" + ids.get(0) + ".html");
            // 填充 vod 各字段，解析出剧集地址
            String ep1 = "https://cdn.example.com/1.m3u8";
            String ep2 = "https://cdn.example.com/2.m3u8";
            vod.setVodPlayFrom("线路1");
            vod.setVodPlayUrl("第01集$" + ep1 + "#第02集$" + ep2);
        } catch (Exception e) {
            SpiderDebug.log(e);
        }
        return Result.string(vod);
    }

    @Override
    public String searchContent(String key, boolean quick) {
        List<Vod> list = new ArrayList<>();
        try {
            String html = OkHttp.string(HOST + "/search?wd=" + key);
            // 解析
        } catch (Exception e) {
            SpiderDebug.log(e);
        }
        return Result.string(list);
    }

    @Override
    public String playerContent(String flag, String id, List<String> vipFlags) {
        return Result.get().parse(0).url(id).string();
    }
}
```

### 5.3 网络层三选一

| 写法 | 适用 | 备注 |
|---|---|---|
| `OkHttp.string(url)` / `OkHttp.post(url, params, header)` | 默认 | 内部用宿主的 OkHttpClient，自动带 TrustAll |
| `HttpURLConnection` + `Tls12.apply(conn)` | 需要精细控制 header/签名/证书 | **4.4 必须显式开 TLS1.2**，见第六章 |
| `org.jsoup.Jsoup` 解析 | 规则型站点 | jsoup 会被折叠进 jar，放心用 |

`OkHttp` 的常用重载：

```java
OkHttp.string(url);
OkHttp.string(url, headerMap);
OkHttp.string(url, paramsMap, headerMap);
OkHttp.post(url, paramsMap);                  // Map<String,String>，返回 String
OkHttp.post(url, paramsMap, headerMap);       // 返回 OkResult，.getBody() / .getResp()
OkHttp.post(url, jsonString, headerMap);
OkHttp.newCall(request);                      // 返回 okhttp3.Response，自己处理
```

### 5.4 调试

三个手段，按顺序试：

1. **`tools/` 里写个 main()**，PC 上直接跑，打印接口返回的 JSON。改一行重跑一次，最快。
2. **`SpiderDebug.log(...)`** —— 进 `logcat`，`adb logcat -s SpiderDebug`。注意它有 `log(String)` 和 `log(Throwable)` 两个重载，后者只打 `getMessage()`，**不打堆栈**；要堆栈就自己 `Log.getStackTraceString(e)`。**Android 4.4 盒子抓不到，见第六章。**
3. **写文件** —— `Path.write(new File("/sdcard/Xxx.log"), text)`，然后 `adb shell cat /sdcard/Xxx.log`。4.4 上唯一可靠的方式。不想引 `utils.Path` 就直接 `FileOutputStream` 手写。

### 5.5 配置

`ysyuan.json` 的 `sites` 数组加一行：

```json
{"key":"Demo","name":"🎬演示","type":3,"api":"csp_Demo","searchable":1,"filterable":1}
```

| 字段 | 说明 |
|---|---|
| `key` | 站点唯一标识 |
| `name` | 显示名，可带 emoji |
| `type` | `3` = 爬虫（java/py/js 都是 3）；`1` = 采集站 |
| `api` | `csp_类名` / `./py/x.py` / `./js/lib/drpy2.min.js` |
| `ext` | 传给 `init(context, extend)` 的字符串；JS 源用来指定脚本 |
| `jar` | 该站点用另外的 jar 时填，不填就用全局 `spider` |
| `searchable` | 是否参与聚合搜索 |
| `quickSearch` | 是否参与快速搜索 |
| `filterable` | 是否显示筛选 |

四种源形态对照：

| 形态 | 配置写法 | 备注 |
|---|---|---|
| Java | `{"api":"csp_Guazi"}` | 打进 `custom_spider.jar` |
| Python | `{"api":"./py/腾讯视频.py"}` | 单文件，见第九章 |
| JS | `{"api":"./js/lib/drpy2.min.js","ext":"./js/优酷[官].js"}` | `ext` 指定业务脚本 |
| XPath 规则 | `{"api":"csp_XYQHiker","jar":"./jar/Yoursmile.jar","ext":"./json/农民影视.json"}` | 换规矩不用改代码 |

---

## 六、Android 4.4 专项

4.4（API 19 / Dalvik）和 Android 9 的差异踩过一遍，写源时注意：

**1. TLS 1.2 默认不开**

4.4 的 `HttpsURLConnection` 只启用 TLSv1，握手 HTTPS 站点直接失败，表现为"整个源没数据、连分类 tab 都不出"。用 `HttpURLConnection` 时必须加一行：

```java
conn = (HttpURLConnection) new URL(url).openConnection();
Tls12.apply(conn);   // 显式启用 TLSv1.2/1.1/1，内部已含 TrustAll
```

`Tls12` 在 `spider/Tls12.java`，两个入口：`apply(HttpURLConnection)` 和 `factory()`。

**2. PKCS#8 私钥解析不了**

`KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(bytes))` 在 4.4 上会抛 `InvalidKeySpecException`。要手写 DER 解析取出 PKCS#1 的 `(n, d)`，用 `RSAPrivateKeySpec` 构造。参考 `Guazi.parseRsaPrivate()`。

**3. 不要用 CRT 参数**

`RSAPrivateCrtKeySpec` 在 4.4 的 OpenSSL 上会抛 `BadPaddingException: RSA routines:OPENSSL_INTERNAL:internal error`。只取 `(n, d)`。

**4. logcat 抓不到 app 日志**

4.4 盒子上 `SpiderDebug.log` 打的东西在 `adb logcat` 里一条都看不到（实测 dump 832 行、0 条匹配）。只能写 `/sdcard/xxx.log`。

**5. 首次登录失败不要抛异常**

`init()` 里抛异常会让宿主判定该源不可用、直接不显示。包一层 try-catch，把重试留到具体请求时。

**6. 语言级别**

`compileOptions` 是 Java 8，lambda 和方法引用由 desugar 处理，可以写。但**运行时 API** 受 API 19 限制：`java.util.function`、`java.time`、`java.nio.file`、`Arrays.stream()`、`String.join()` 全都没有。字符串拼接用 `TextUtils.join()` 或手写循环。

---

## 七、打包链路

`jar/genJar.bat` 逐步：

```
1. del custom_spider.jar             清旧产物
2. baksmali d classes.dex            APK 的 dex → smali（R8 已混淆完的）
   ↓
3. rd spider.jar\smali\...\{spider,parser,js}   清空搬运目标
4. move Smali_classes\...\{spider,parser,js}    只搬这 3 个包
   ↓
5. apktool b spider.jar -c           重新打包成 dex.jar
6. move dex.jar → custom_spider.jar
7. certUtil -hashfile ... MD5        生成 .md5
```

dex 来源：`app/build/intermediates/dex/release/minifyReleaseWithR8/classes.dex`。

**已知问题**：第 4 步的 `parser` 包在本仓库根本不存在（`com/github/catvod/` 下只有 9 个包，没有 `parser`）。`move` 会报"系统找不到指定的文件"，但 `@echo off` 且没有 `errorlevel` 检查，脚本继续往下跑，不影响产物。以后真要加 `parser` 包，这里不用改。

**R8 侧的两个关键约束**：

```proguard
-keep class com.github.catvod.spider.* { public <methods>; }   // 类名保留，public 方法保留
-keepattributes *Annotation*                                   // @SerializedName 要留着
-keepclassmembers,allowobfuscation class * { @com.google.gson.annotations.SerializedName <fields>; }
```

- 源类的**类名和 public 方法名不混淆**（否则 `csp_Xxx` 反射找不到）
- 自定义数据类的字段**会混淆**，所以要么加 `@SerializedName`，要么直接 `JSONObject` 手动取值
- 别写 `Class.forName("com.github.catvod.spider.Xxx")` 这类按类名反射自己的代码——折叠后类名变了

---

## 八、现有源状态

70 个源按依赖形态分三类：

**A. 自包含（10 个）** —— 不 import `bean`/`utils`/`net`/`api`，全手写

```
DiDuan  Guazi  Keke  MaiTian  ReBo  Init  JSDemo  Tls12  XPathFilter  XPathMacFilter
```

其中 5 个业务源（`DiDuan`/`Guazi`/`Keke`/`MaiTian`/`ReBo`）是 4.4 适配时重写的，统一用 `HttpURLConnection` + `Tls12` + 手拼 JSON，不依赖任何可能被裁掉的东西。**新写源想稳，照这 5 个抄。**

**B. 常规写法（60 个）** —— `bean.Result/Vod` + `OkHttp` + `jsoup`

依赖被 R8 折叠进 jar，能正常跑。但 jsoup 解析型站点对 4.4 的设备内存不友好，大页面容易 OOM。

**C. 需要外部 jar / 规则（配置里带 `jar` 或 `ext`）**

```
农民影视   csp_XYQHiker + jar/Yoursmile.jar + json/农民影视.json
荐片       csp_Jianpian  + jar/Yoursmile.jar + json/jianpian.json
爱听音乐   csp_Music1    + jar/so.jar        + json/Music1.json
```

这类改了 `custom_spider.jar` 不影响，改的是各自的 jar 和 json。

---

## 九、Python 源

`py/` 下 264 个文件（顶层 151 个 + `y/` 113 个），**单文件就是一个源**，文件名即站点名。

脚本头固定：

```python
import sys
sys.path.append('..')
from base.spider import Spider

class Spider(Spider):
```

类名必须叫 `Spider`。方法签名（以 `可可影视.py` 为准）：

```python
def init(self, extend="")
def getName(self)
def homeContent(self, filter)
def homeVideoContent(self)
def categoryContent(self, tid, pg, filter, extend)
def detailContent(self, ids)
def searchContent(self, key, quick, pg='1')
def playerContent(self, flag, id, vipFlags)
def isVideoFormat(self, url)
def manualVideoCheck(self)
def localProxy(self, params)
```

和 Java 侧最大的区别：**返回 dict，不是 JSON 字符串**。

```python
return {'class': [{'type_id': '1', 'type_name': '电影'}],
        'filters': {}, 'list': [], 'parse': 0, 'jx': 0}
```

配置：

```json
{"key":"kkys","name":"可可影视","type":3,"api":"./py/可可影视.py","searchable":1}
```

改 py 源**不需要重新打 jar**，替换文件就生效。常用库 `requests` / `pyquery` / `re` / `json`，复杂页面用 `pyquery` 比 Java 的 jsoup 短得多。

代价是 4.4 设备上 chaquopy 起 Python 3 内存吃紧，大列表页容易卡；同一站点如果有 java 和 py 两版，优先 java。

---

## 十、已知坑

| 现象 | 原因 | 处理 |
|---|---|---|
| 改了代码装了 jar 还是旧行为 | 宿主按 md5 缓存 | 同步改 `ysyuan.json` 的 md5，再 `am force-stop` |
| 源不显示 / 一点就退出 | `init()` 抛异常 | 包 try-catch |
| 首页只有"主页"一个 tab | `homeContent` 失败 | 多半是 TLS，挂 `Tls12` |
| 详情页线路错位、点了第 1 集播第 2 集 | `vod_play_from` 与 `vod_play_url` 的 `$$$` 数量不一致 | 数一遍 |
| JSON 键名变成 `a`、`b` | 自定义 bean 缺 `@SerializedName` | 加注解，或少用 bean |
| `NoClassDefFoundError` | 用了没被折叠也没被 keep 的库 | 换成 `jsoup`/`gson`/`okhttp3`/`org.json` |
| 4.4 上 `logcat` 空白 | 平台限制 | 写 `/sdcard` 文件 |

---

## 十一、相关文档

- `Guazi逆向记录.md` —— 加固壳脱壳（CompactDex / `InMemoryDexClassLoader`）、瓜子 3.0.6.5 全协议、RSA/AES 签名链、4.4 三个坑、`Tls12` 用法
