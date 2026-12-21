package com.github.catvod.spider;

import com.github.catvod.bean.Vod;
import com.github.catvod.crawler.Spider;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.utils.Json;
import com.github.catvod.utils.Path;
import com.github.catvod.utils.Response;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.annotations.SerializedName;

import java.io.File;
import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.Headers;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;

/**
 * 123网盘API操作类
 * 提供123网盘的文件分享、下载、播放等功能
 *
 * 移植说明: 老版 Kotlin object com.github.catvod.api.Pan123Api 翻译为 Java 并迁入
 * spider 包, INSTANCE 单例与 regex 静态字段保持老名 (Cloud 用 Pan123Api.regex);
 * bean.pan123 与 Pan123Handler 内联, 弹窗输入账号 (宿主 UI) 去掉,
 * 无缓存账号时仅打日志; net.OkHttp 改 okhttp3 类内 Http; Result 改 Response;
 * Launcher 本地代理改由 Pan123 provider 的实例 proxy()+proxyUrl() 承担,
 * 本类 playerContent 保留为直链版。逻辑与老版一致。
 */
public class Pan123Api {
    public static final String regex =
            "https://(123592\\.com|123912\\.com|123865\\.com|123684\\.com|www\\.123684\\.com|www\\.123865\\.com|www\\.123912\\.com|www\\.123pan\\.com|www\\.123pan\\.cn|www\\.123592\\.com)/s/([^/]+)";

    private static final String api = "https://www.123684.com/b/api/share/";
    private static final String loginUrl = "https://login.123pan.com/api/user/sign_in";
    private static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Safari/537.36";

    public static final Pan123Api INSTANCE = new Pan123Api();

    private String authToken = "";

    private Pan123Api() {
    }

    public static Pan123Api get() {
        return INSTANCE;
    }

    public void init() {
    }

    private String getAuth() {
        if (!authToken.isBlank()) return authToken;
        return Handler.get().getAuth();
    }

    public JsonObject login(String passport, String password) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("passport", passport);
        data.put("password", password);
        data.put("remember", true);
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("User-Agent", UA);
        headers.put("Content-Type", "application/json");
        headers.put("App-Version", "43");
        headers.put("Referer", "https://login.123pan.com/centerlogin?redirect_url=https%3A%2F%2Fwww.123684.com&source_page=website");
        headers.put("Accept", "application/json, text/plain, */*");
        headers.put("Origin", "https://login.123pan.com");
        headers.put("Connection", "keep-alive");
        headers.put("Accept-Language", "zh-CN,zh;q=0.9");
        try {
            Http.Res response = Http.postJson(loginUrl, new Gson().toJson(data), headers);
            SpiderDebug.log("登录请求信息：");
            SpiderDebug.log("URL: " + loginUrl);
            SpiderDebug.log("账号: " + passport);
            SpiderDebug.log("响应内容: " + response.body);
            if (response.code == 200) {
                JsonObject authData = safeObject(response.body);
                SpiderDebug.log("解析后的响应数据: " + authData);
                if (authData.has("data") && authData.getAsJsonObject("data").has("token")) {
                    authToken = authData.getAsJsonObject("data").get("token").getAsString();
                    SpiderDebug.log("登录成功");
                    return authData.getAsJsonObject("data");
                }
            }
            throw new RuntimeException("登录失败: HTTP状态码=" + response.code + ", 响应=" + response.body);
        } catch (RuntimeException e) {
            SpiderDebug.log("登录过程中发生错误: " + e.getMessage());
            throw e;
        }
    }

    public Map<String, String> getShareData(String url) {
        SpiderDebug.log("123链接：" + url);
        String sharePwd = "";
        String lurl;
        try {
            lurl = URLDecoder.decode(url, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            lurl = url;
        }
        if (lurl.contains("提取码") && !lurl.contains("?")) {
            lurl = lurl.replaceAll("提取码[:：]", "?");
        }
        if (lurl.contains("提取码") && lurl.contains("?")) {
            lurl = lurl.replaceAll("提取码[:：]?", "");
        }
        if (lurl.contains("：")) {
            lurl = lurl.replace("：", "");
        }
        Matcher matcher = Pattern.compile(regex).matcher(lurl);
        if (lurl.contains("?")) {
            String queryPart = lurl.split("\\?", 2)[1];
            if (Pattern.compile("[A-Za-z0-9]+").matcher(queryPart).find()) {
                String[] parts = queryPart.split("=");
                if (parts.length > 1) sharePwd = parts[1];
            }
        }
        if (matcher.find()) {
            String match = matcher.group(2) == null ? "" : matcher.group(2);
            String key;
            if (match.contains("?")) key = match.split("\\?")[0];
            else if (match.contains(".html")) key = match.replace(".html", "");
            else if (match.contains("www")) key = matcher.group(1) == null ? match : matcher.group(1);
            else key = match;
            Map<String, String> result = new LinkedHashMap<>();
            result.put("key", key);
            result.put("sharePwd", sharePwd);
            return result;
        }
        return Collections.emptyMap();
    }

    public List<ShareInfo> getFilesByShareUrl(String shareKey, String sharePwd) {
        List<ShareInfo> cate = getShareInfo(shareKey, sharePwd, 0, 0);
        if (cate.isEmpty()) {
            SpiderDebug.log("该分享已被取消，无法访问");
            throw new RuntimeException("该分享已被取消，无法访问");
        }
        return cate;
    }

    private List<ShareInfo> getShareInfo(String shareKey, String sharePwd, int next, long parentFileId) {
        List<ShareInfo> folders = new ArrayList<>();
        List<ShareInfo> videos = new ArrayList<>();
        String url = api + "get?limit=100&next=" + next + "&orderBy=file_name&orderDirection=asc&shareKey=" + shareKey.trim()
                + "&SharePwd=" + (sharePwd == null ? "" : sharePwd) + "&ParentFileId=" + parentFileId + "&Page=1";
        try {
            String response = Http.get(url, null, Map.of("User-Agent", UA)).body;
            JsonObject data = safeObject(response);
            if (data.has("code") && data.get("code").getAsInt() == 5103) {
                SpiderDebug.log("123获取文件列表出错：" + data.get("message").getAsString());
                return Collections.emptyList();
            }
            JsonObject info = data.getAsJsonObject("data");
            if (info.get("Len").getAsLong() <= 0) return Collections.emptyList();
            int nextValue = info.get("Next").getAsInt();
            for (JsonElement item : info.getAsJsonArray("InfoList")) {
                JsonObject itemObj = item.getAsJsonObject();
                ShareInfo shareInfo = new ShareInfo(
                        itemObj.get("FileName").getAsString(), shareKey, sharePwd, nextValue,
                        itemObj.get("FileId").getAsLong(), itemObj.get("S3KeyFlag").getAsString(),
                        itemObj.get("Size").getAsLong(), itemObj.get("Etag").getAsString());
                if (itemObj.get("Category").getAsInt() == 0) folders.add(shareInfo);
                else if (itemObj.get("Category").getAsInt() == 2) videos.add(shareInfo);
            }
            for (ShareInfo folder : folders) {
                videos.addAll(getShareInfo(folder.shareKey, folder.sharePwd, folder.next, folder.fileId));
            }
            return videos;
        } catch (Exception e) {
            SpiderDebug.log("获取分享信息时发生错误: " + e.getMessage());
            return Collections.emptyList();
        }
    }

    public String getDownload(String shareKey, long fileId, String s3KeyFlag, long size, String etag) {
        SpiderDebug.log("获取下载链接参数：");
        SpiderDebug.log("ShareKey: " + shareKey);
        SpiderDebug.log("FileID: " + fileId);
        SpiderDebug.log("S3KeyFlag: " + s3KeyFlag);
        SpiderDebug.log("Size: " + size);
        SpiderDebug.log("Etag: " + etag);
        String auth = getAuth();
        SpiderDebug.log("Auth Token: " + auth.substring(0, Math.min(30, auth.length())) + "...");
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("ShareKey", shareKey);
        data.put("FileID", fileId);
        data.put("S3KeyFlag", s3KeyFlag);
        data.put("Size", size);
        data.put("Etag", etag);
        String url = api + "download/info";
        SpiderDebug.log("请求URL: " + url);
        SpiderDebug.log("请求数据: " + new Gson().toJson(data));
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("User-Agent", UA);
        headers.put("Content-Type", "application/json");
        headers.put("Authorization", "Bearer " + auth);
        headers.put("platform", "android");
        try {
            Http.Res response = Http.postJson(url, new Gson().toJson(data), headers);
            SpiderDebug.log("响应状态码: " + response.code);
            SpiderDebug.log("响应内容: " + response.body);
            if (response.code == 200) {
                JsonObject responseData = safeObject(response.body);
                if (responseData.has("data") && responseData.getAsJsonObject("data").has("DownloadURL")) {
                    String encodeUrl = responseData.getAsJsonObject("data").get("DownloadURL").getAsString();
                    HttpUrl parsed = HttpUrl.parse(encodeUrl);
                    return base64Decode(parsed == null ? null : parsed.queryParameter("params"));
                }
            }
            throw new RuntimeException("获取下载链接失败: HTTP状态码=" + response.code + ", 响应=" + response.body);
        } catch (RuntimeException e) {
            SpiderDebug.log("获取下载链接时发生错误: " + e.getMessage());
            throw e;
        }
    }

    public List<Map<String, String>> getLiveTranscoding(String shareKey, long fileId, String s3KeyFlag, long size, String etag) {
        String url = "https://www.123684.com/b/api/video/play/info?etag=" + etag + "&size=" + size + "&from=1&shareKey=" + shareKey;
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("User-Agent", UA);
        headers.put("Authorization", "Bearer " + getAuth());
        headers.put("Content-Type", "application/json;charset=UTF-8");
        headers.put("platform", "android");
        try {
            String response = Http.get(url, null, headers).body;
            JsonObject downData = safeObject(response);
            if (downData.has("data") && downData.getAsJsonObject("data").has("video_play_info")) {
                List<Map<String, String>> videoInfo = new ArrayList<>();
                for (JsonElement item : downData.getAsJsonObject("data").getAsJsonArray("video_play_info")) {
                    JsonObject itemObj = item.getAsJsonObject();
                    if (itemObj.has("url") && !itemObj.get("url").isJsonNull()) {
                        String resolution = itemObj.has("resolution") ? itemObj.get("resolution").getAsString() : "";
                        videoInfo.add(Map.of("name", resolution, "url", itemObj.get("url").getAsString()));
                    }
                }
                return videoInfo;
            }
        } catch (Exception e) {
            SpiderDebug.log("获取视频播放链接时发生错误: " + e.getMessage());
        }
        return Collections.emptyList();
    }

    public String[] getPlayFormatList() {
        return new String[]{"原画"};
    }

    public Vod getVod(String key, String sharePwd) {
        return buildVod(key, sharePwd).vod;
    }

    /** 新版 Vod 无 getter, 供 provider 取 vod_play_url。 */
    public String getVodPlayUrl(String key, String sharePwd) {
        return buildVod(key, sharePwd).playUrl;
    }

    private static class VodResult {
        Vod vod;
        String playUrl;
    }

    private VodResult buildVod(String key, String sharePwd) {
        List<ShareInfo> list = getFilesByShareUrl(key, sharePwd);
        VodPlayBuilder builder = new VodPlayBuilder();
        for (int i = 0; i < getPlayFormatList().length; i++) {
            List<VodPlayBuilder.PlayUrl> playUrls = new ArrayList<>();
            for (ShareInfo item : list) {
                VodPlayBuilder.PlayUrl play = new VodPlayBuilder.PlayUrl();
                play.name = "[" + getSize(item.Size) + "]" + item.filename;
                play.url = encodeParam(item.shareKey, String.valueOf(item.fileId), item.S3KeyFlag, String.valueOf(item.Size), item.Etag);
                playUrls.add(play);
            }
            builder.append("pan123" + getPlayFormatList()[i], playUrls);
        }
        VodPlayBuilder.BuildResult buildResult = builder.build();
        VodResult result = new VodResult();
        result.playUrl = buildResult.vodPlayUrl;
        result.vod = Vod.create().id(encodeParam(key, sharePwd)).pic("").year("").name("").content("")
                .playFrom(buildResult.vodPlayFrom).playUrl(buildResult.vodPlayUrl);
        return result;
    }

    /** 供 provider 拼 proxy 地址; 参数不合法返回 null。 */
    public String getDownloadUrl(String id) {
        String[] itemJson = decodeParam(id, 5);
        if (itemJson == null) itemJson = id.split("\\+\\+");
        if (itemJson.length < 5) return null;
        SpiderDebug.log("播放参数：" + String.join(",", itemJson));
        return getDownload(itemJson[0], Long.parseLong(itemJson[1]), itemJson[2], Long.parseLong(itemJson[3]), itemJson[4]);
    }

    public static Map<String, String> getPlayHeaders() {
        return Map.of("User-Agent", UA);
    }

    public String playerContent(String id, String flag) {
        String url = getDownloadUrl(id);
        if (url == null) return Response.notify("播放参数错误");
        return Response.create().url(url).format("application/octet-stream").header(getPlayHeaders()).string();
    }

    // ---------- bean.pan123 内联 ----------
    public static class ShareInfo {
        public final String filename;
        public final String shareKey;
        public final String sharePwd;
        public final int next;
        public final long fileId;
        public final String S3KeyFlag;
        public final long Size;
        public final String Etag;

        public ShareInfo(String filename, String shareKey, String sharePwd, int next, long fileId, String s3KeyFlag, long size, String etag) {
            this.filename = filename;
            this.shareKey = shareKey;
            this.sharePwd = sharePwd;
            this.next = next;
            this.fileId = fileId;
            this.S3KeyFlag = s3KeyFlag;
            this.Size = size;
            this.Etag = etag;
        }
    }

    static class User {
        @SerializedName("expire")
        long expire;
        @SerializedName("cookie")
        String cookie;
        @SerializedName("userName")
        String userName;
        @SerializedName("password")
        String password;

        void clean() {
            cookie = "";
            userName = "";
            password = "";
            expire = 0L;
        }
    }

    static class Cache {
        @SerializedName("user")
        private User user;

        static Cache objectFrom(String str) {
            if (str == null || str.isEmpty()) return new Cache();
            SpiderDebug.log("Cache.objectFrom: " + str);
            try {
                Cache item = new Gson().fromJson(str, Cache.class);
                return item == null ? new Cache() : item;
            } catch (Exception e) {
                return new Cache();
            }
        }

        User getUser() { return user == null ? new User() : user; }

        void setUserInfo(User user) {
            this.user = user;
            String text = toString();
            SpiderDebug.log("Cache.saveUser: " + text);
            new Thread(() -> Path.write(new File(Path.tv(), "pan123"), text.getBytes(StandardCharsets.UTF_8))).start();
        }

        @Override
        public String toString() {
            return new Gson().toJson(this);
        }
    }

    // ---------- Pan123Handler 内联 (去掉弹窗 UI) ----------
    static class Handler {
        private Cache cache;
        private String auth = "";
        private String userName = "";
        private String passwd = "";
        private long expire = 0L;

        private static class Loader {
            static volatile Handler INSTANCE = new Handler();
        }

        static Handler get() { return Loader.INSTANCE; }

        File getCache() { return new File(Path.tv(), "pan123"); }

        String getAuth() { return auth; }

        private Handler() {
            cache = Cache.objectFrom(Path.read(getCache()));
            userName = cache.getUser().userName;
            passwd = cache.getUser().password;
            auth = cache.getUser().cookie == null ? "" : cache.getUser().cookie;
            expire = cache.getUser().expire;
            if (isNotBlank(userName) && isNotBlank(passwd)) {
                if (isBlank(auth) || expire == 0L || System.currentTimeMillis() > expire) {
                    SpiderDebug.log("auth 为空或者登录已过期");
                    loginWithPassword(userName, passwd);
                }
            } else {
                SpiderDebug.log("userName passwd 为空, 请预置 pan123 缓存账号 (弹窗输入已去掉)");
            }
        }

        void loginWithPassword(String uname, String passwd) {
            try {
                JsonObject json = INSTANCE.login(uname, passwd);
                if (json != null) {
                    User user = new User();
                    user.cookie = json.get("token").getAsString();
                    user.password = passwd;
                    user.userName = uname;
                    user.expire = json.get("refresh_token_expire_time").getAsLong() * 1000;
                    this.auth = json.get("token").getAsString();
                    cache.setUserInfo(user);
                    SpiderDebug.log("123登录成功");
                } else {
                    SpiderDebug.log("123登录失败");
                }
            } catch (Exception e) {
                SpiderDebug.log("登录失败: " + e.getMessage());
            }
        }
    }

    // 老版 Vod.VodPlayBuilder 复刻
    static class VodPlayBuilder {
        private final List<String> vodPlayFrom = new ArrayList<>();
        private final List<String> vodPlayUrl = new ArrayList<>();

        VodPlayBuilder append(String playFrom, List<PlayUrl> playUrl) {
            vodPlayFrom.add(playFrom);
            List<String> list = new ArrayList<>();
            for (PlayUrl url : playUrl) list.add(url.name.replace("m3u8", "") + '$' + url.url);
            vodPlayUrl.add(String.join("#", list));
            return this;
        }

        BuildResult build() {
            BuildResult result = new BuildResult();
            result.vodPlayFrom = String.join("$$$", vodPlayFrom);
            result.vodPlayUrl = String.join("$$$", vodPlayUrl);
            return result;
        }

        static class BuildResult {
            String vodPlayFrom;
            String vodPlayUrl;
        }

        static class PlayUrl {
            String flag;
            String name;
            String url;
        }
    }

    // ---------- 老版 net.OkHttp/OkResult 的类内复刻 (okhttp3) ----------
    static class Http {
        private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
                .dns(Spider.safeDns())
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .build();

        static class Res {
            final int code;
            final String body;
            final Map<String, List<String>> headers;

            Res(int code, String body, Map<String, List<String>> headers) {
                this.code = code;
                this.body = body == null ? "" : body;
                this.headers = headers == null ? Collections.emptyMap() : headers;
            }
        }

        private static Headers headers(Map<String, String> header) {
            Headers.Builder builder = new Headers.Builder();
            if (header != null) {
                for (Map.Entry<String, String> e : header.entrySet()) {
                    if (e.getKey() != null && e.getValue() != null) builder.add(e.getKey(), e.getValue());
                }
            }
            return builder.build();
        }

        private static Res execute(Request request) {
            try (okhttp3.Response response = CLIENT.newCall(request).execute()) {
                return new Res(response.code(), response.body() == null ? "" : response.body().string(), response.headers().toMultimap());
            } catch (IOException e) {
                return new Res(500, "", Collections.emptyMap());
            }
        }

        static Res get(String url, Map<String, String> params, Map<String, String> header) {
            String full = url;
            if (params != null && !params.isEmpty()) {
                StringBuilder sb = new StringBuilder(url).append('?');
                for (Map.Entry<String, String> e : params.entrySet()) sb.append(e.getKey()).append('=').append(e.getValue()).append('&');
                full = sb.substring(0, sb.length() - 1);
            }
            return execute(new Request.Builder().url(full).headers(headers(header)).build());
        }

        static Res postJson(String url, String json, Map<String, String> header) {
            RequestBody body = RequestBody.create((json == null ? "" : json).getBytes(java.nio.charset.StandardCharsets.UTF_8), MediaType.get("application/json; charset=utf-8"), 0, (json == null ? "" : json).getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
            return execute(new Request.Builder().url(url).headers(headers(header)).post(body).build());
        }
    }

    // ---------- 老版 Util/Json 小工具复刻 ----------
    static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    static boolean isNotBlank(String s) {
        return !isBlank(s);
    }

    static JsonObject safeObject(String str) {
        try {
            JsonObject obj = Json.safeObject(Json.parse(str));
            return obj == null ? new JsonObject() : obj;
        } catch (Exception e) {
            return new JsonObject();
        }
    }

    static String encodeParam(String... values) {
        JsonArray array = new JsonArray();
        if (values != null) for (String value : values) array.add(value == null ? "" : value);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(array.toString().getBytes(StandardCharsets.UTF_8));
    }

    static String[] decodeParam(String data, int size) {
        if (data == null || data.isEmpty()) return null;
        try {
            JsonElement element = Json.parse(new String(Base64.getUrlDecoder().decode(data), StandardCharsets.UTF_8));
            if (element == null || !element.isJsonArray() || element.getAsJsonArray().size() != size) return null;
            String[] values = new String[size];
            for (int i = 0; i < size; i++) values[i] = element.getAsJsonArray().get(i).getAsString();
            return values;
        } catch (Throwable e) {
            return null;
        }
    }

    static String base64Decode(String s) {
        if (s == null || s.isEmpty()) return "";
        return new String(Base64.getMimeDecoder().decode(s), StandardCharsets.UTF_8);
    }

    static String getSize(double size) {
        if (size <= 0) return "";
        if (size > 1024 * 1024 * 1024 * 1024.0) return String.format(Locale.getDefault(), "%.2f%s", size / (1024 * 1024 * 1024 * 1024.0), "TB");
        if (size > 1024 * 1024 * 1024.0) return String.format(Locale.getDefault(), "%.2f%s", size / (1024 * 1024 * 1024.0), "GB");
        if (size > 1024 * 1024.0) return String.format(Locale.getDefault(), "%.2f%s", size / (1024 * 1024.0), "MB");
        return String.format(Locale.getDefault(), "%.2f%s", size / 1024.0, "KB");
    }
}
