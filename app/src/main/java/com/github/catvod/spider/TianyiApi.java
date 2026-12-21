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
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.crypto.Cipher;

import okhttp3.FormBody;
import okhttp3.Headers;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;

/**
 * 移植说明: 老版 com.github.catvod.api.TianyiApi 迁入 spider 包;
 * bean.tianyi/* 内联为静态内部类; TianYiHandler 的账号密码登录/刷新 cookie
 * 内联为 Handler 内部类, 扫码与弹窗输入 (宿主 UI) 去掉, 无缓存账号时仅打日志,
 * 账号密码请通过 ext (tianyicookie 的 username/password) 传入;
 * net.OkHttp/OkResult 改 okhttp3 类内 Http; Result 改 Response;
 * Launcher 本地代理改由 TianYi provider 的实例 proxy()+proxyUrl() 承担,
 * 本类 playerContent 保留为直链版。逻辑与老版一致。
 */
public class TianyiApi {
    private final String apiUrl = "https://cloud.189.cn/api/open/share/";
    public static final String URL_CONTAIN = "cloud.189.cn/";

    private final Map<String, JsonObject> shareTokenCache = new HashMap<>();
    private String sessionKey = "";
    private final Handler handler;
    private final SimpleCookieJar cookieJar;

    public String[] getPlayFormatList() {
        return new String[]{"天意"};
    }

    private static class Loader {
        static volatile TianyiApi INSTANCE = new TianyiApi();
    }

    public static TianyiApi get() {
        return Loader.INSTANCE;
    }

    private TianyiApi() {
        handler = Handler.get();
        cookieJar = handler.getCookieJar();
        try {
            handler.init();
        } catch (Exception e) {
            SpiderDebug.log("天翼初始化失败: " + e.getMessage());
        }
    }

    public void setCookie(String token) throws Exception {
        if (isNotBlank(token)) {
            JsonObject obj = safeObject(token);
            if (Objects.nonNull(obj) && obj.size() > 0) {
                handler.setCookie(obj);
                if (obj.has("username") && obj.has("password")
                        && obj.get("username").isJsonPrimitive() && obj.get("password").isJsonPrimitive()) {
                    handler.loginWithPassword(obj.get("username").getAsString(), obj.get("password").getAsString());
                }
            }
        }
        if (!isCookieValid()) {
            SpiderDebug.log("CookieJar不合法，请重新登录");
        }
        getUserSizeInfo();
        this.sessionKey = getUserBriefInfo();
    }

    private boolean isCookieValid() {
        if (cookieJar.getCookieStore().isEmpty()) {
            SpiderDebug.log("CookieJar为空");
            return false;
        }
        for (Map<String, String> cookieMap : cookieJar.getCookieStore().values()) {
            for (Map.Entry<String, String> e : cookieMap.entrySet()) {
                if (e.getKey().equals("SSON") && isNotBlank(e.getValue())) {
                    SpiderDebug.log("SSON 不为空");
                    return true;
                }
            }
        }
        SpiderDebug.log("CookieJar 不合法，重新登录");
        return false;
    }

    private Map<String, String> getHeaders() {
        Map<String, String> headers = new HashMap<>();
        headers.put("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) quark-cloud-drive/2.5.20 Chrome/100.0.4896.160 Electron/18.3.5.4-b478491100 Safari/537.36 Channel/pckk_other_ch");
        headers.put("Content-Type", "application/x-www-form-urlencoded");
        headers.put("accept", "application/json;charset=UTF-8");
        headers.put("cookie", cookieJar.loadForRequest("https://cloud.189.cn/api/portal/getNewVlcVideoPlayUrl.action"));
        if (isNotBlank(sessionKey)) headers.put("sessionKey", sessionKey);
        return headers;
    }

    public File getCache() {
        return new File(Path.tv(), "tianyi");
    }

    public Vod getVod(ShareData shareData) throws Exception {
        VodResult result = buildVod(shareData);
        return result == null ? null : result.vod;
    }

    /** 新版 Vod 无 getter, 供 provider 取 vod_play_url (与 getVod 同一次列表逻辑)。 */
    public String getVodPlayUrl(ShareData shareData) throws Exception {
        VodResult result = buildVod(shareData);
        return result == null ? "" : result.playUrl;
    }

    private static class VodResult {
        Vod vod;
        String playUrl;
    }

    private VodResult buildVod(ShareData shareData) throws Exception {
        getShareToken(shareData);
        List<Item> files = new ArrayList<>();
        List<Item> subs = new ArrayList<>();
        try {
            listFile(1, shareData, files, subs, shareData.getShareId(), shareData.getFolderId(), 1);
        } catch (Exception e) {
            SpiderDebug.log("Files list is empty!");
            throw new RuntimeException("该分享已被取消，无法访问");
        }
        if (files.isEmpty()) return null;
        List<String> vodItems = new ArrayList<>();
        for (Item item : files) vodItems.add(item.getEpisodeUrl("电影"));
        String playUrl = String.join("#", vodItems);
        VodResult result = new VodResult();
        result.playUrl = playUrl;
        result.vod = Vod.create().id("").content("").pic("").name("")
                .playUrl(playUrl).playFrom("天意").typeName("天意云盘");
        return result;
    }

    /** 供 provider 拼 proxy 地址: 返回真实下载直链。params 为 decodeParamCompat(id,2)。 */
    public String getDownloadUrl(String[] params) throws Exception {
        return getDownload(params[1], params[0]);
    }

    /** 供 provider 拼 proxy 地址: 播放请求头。 */
    public Map<String, String> getPlayHeaders() {
        Map<String, String> header = getHeaders();
        header.remove("Host");
        header.remove("Content-Type");
        header.put("Cookie", cookieJar.loadForRequest("https://cloud.189.cn/api/portal/getNewVlcVideoPlayUrl.action"));
        return header;
    }

    public String playerContent(String[] split, String flag) throws Exception {
        String playUrl = getDownloadUrl(split);
        return Response.create().url(playUrl).format("application/octet-stream").header(getPlayHeaders()).string();
    }

    private String api(String url, Map<String, String> params, Map<String, Object> data, Integer retry, String method) throws Exception {
        int leftRetry = retry != null ? retry : 3;
        Http.Res result = "GET".equals(method)
                ? Http.get(this.apiUrl + url, params, getHeaders())
                : Http.postJson(this.apiUrl + url, new Gson().toJson(data), getHeaders());
        if (result.code != 200 && leftRetry > 0) {
            SpiderDebug.log("api error code:" + result.code);
            Thread.sleep(1000);
            return api(url, params, data, leftRetry - 1, method);
        }
        return result.body;
    }

    public ShareData getShareData(String url, String accessCode) {
        Matcher accessMatcher = Pattern.compile("访问码[：:]([a-zA-Z0-9]+)").matcher(url);
        if (accessMatcher.find()) {
            accessCode = accessMatcher.group(1);
        } else if (accessCode == null || accessCode.isEmpty()) {
            accessCode = "";
        }
        String shareCode = null;
        Matcher matcher = Pattern.compile("https?:\\/\\/cloud\\.189\\.cn\\/web\\/share\\?code=([^&\\s]+)").matcher(url);
        if (matcher.find() && matcher.group(1) != null) {
            shareCode = matcher.group(1);
        } else {
            Matcher fallbackMatcher = Pattern.compile("https?:\\/\\/cloud\\.189\\.cn\\/t/([^\\s]+)").matcher(url);
            if (fallbackMatcher.find()) shareCode = fallbackMatcher.group(1);
        }
        ShareData shareData = new ShareData(shareCode, "0");
        shareData.setSharePwd(accessCode);
        return shareData;
    }

    private String getUserBriefInfo() throws Exception {
        Http.Res result = Http.get("https://cloud.189.cn/api/portal/v2/getUserBriefInfo.action", new HashMap<>(), getHeaders());
        JsonObject obj = safeObject(result.body);
        return obj.get("sessionKey") == null ? "" : obj.get("sessionKey").getAsString();
    }

    private String getUserSizeInfo() throws Exception {
        Http.Res result = Http.get("https://cloud.189.cn/api/portal/getUserSizeInfo.action", new HashMap<>(), getHeaders());
        JsonObject res = safeObject(result.body);
        if (isBlank(result.body) || (res.get("errorCode") != null && res.get("errorCode").getAsString().equals("InvalidSessionKey"))) {
            handler.refreshCookie();
        }
        return "";
    }

    private void getShareToken(ShareData shareData) throws Exception {
        if (!this.shareTokenCache.containsKey(shareData.getShareId())) {
            JsonObject shareToken = safeObject(api("getShareInfoByCodeV2.action?noCache=0.8886566349412803&shareCode=" + shareData.getShareId(), new HashMap<>(), new HashMap<>(), 0, "GET"));
            try {
                if (shareToken.get("res_code") != null && shareToken.get("res_code").getAsInt() == 0) {
                    shareData.setShareId(shareToken.get("shareId").getAsString());
                    shareData.setShareMode(shareToken.get("shareMode").getAsInt());
                    shareData.setFolder(shareToken.get("isFolder").getAsBoolean());
                    shareData.setFileId(shareToken.get("fileId").getAsString());
                    shareData.setFolderId(shareToken.get("fileId").getAsString());
                    this.shareTokenCache.put(shareData.getShareId(), shareToken);
                }
            } catch (Exception e) {
                SpiderDebug.log("该分享已被取消，无法访问");
                throw new RuntimeException("该分享已被取消，无法访问");
            }
        }
    }

    private JsonArray listFile(int shareIndex, ShareData shareData, List<Item> videos, List<Item> subtitles, String shareId, String folderId, Integer page) throws Exception {
        int prePage = 200;
        page = page != null ? page : 1;
        String url = "listShareDir.action?" + "pageNum=" + page + "&pageSize=" + prePage + "&fileId=" + folderId + "&shareDirFileId=" + folderId + "&isFolder=" + shareData.getFolder() + "&shareId=" + shareId + "&shareMode=" + shareData.getShareMode() + "&iconOption=5" + "&orderBy=filename" + "&descending=false" + "&accessCode=" + shareData.getSharePwd();
        JsonObject listData = safeObject(api(url, Collections.emptyMap(), Collections.emptyMap(), 0, "GET"));
        if (listData.get("res_code") == null || listData.get("res_code").getAsInt() != 0) return new JsonArray();
        JsonObject fileListAO = listData.getAsJsonObject("fileListAO");
        if (fileListAO == null) return new JsonArray();
        if (fileListAO.get("count").getAsInt() == 0 && fileListAO.get("fileListSize").getAsInt() == 0) return new JsonArray();
        JsonArray items = fileListAO.getAsJsonArray("fileList");
        JsonArray subDir = fileListAO.getAsJsonArray("folderList");
        for (JsonElement item : items) {
            JsonObject obj = item.getAsJsonObject();
            if (obj.get("mediaType").getAsInt() == 3) {
                if (obj.get("size").getAsLong() < 1024 * 1024 * 5) continue;
                videos.add(Item.objectFrom(obj, shareData.getShareId(), shareIndex));
            }
        }
        if (fileListAO.get("count").getAsInt() > (items.size() + subDir.size())) {
            items.addAll(listFile(shareIndex, shareData, videos, subtitles, shareId, folderId, page + 1));
        }
        for (JsonElement dir : subDir) {
            String subfolderId = dir.getAsJsonObject().get("id").getAsString();
            items.addAll(listFile(shareIndex, shareData, videos, subtitles, shareId, subfolderId, null));
        }
        return items;
    }

    private Map<String, Object> findBestLCS(Item mainItem, List<Item> targetItems) {
        List<Map<String, Object>> results = new ArrayList<>();
        int bestMatchIndex = 0;
        for (int i = 0; i < targetItems.size(); i++) {
            LcsResult current = lcs(mainItem.getName(), targetItems.get(i).getName());
            Map<String, Object> result = new HashMap<>();
            result.put("target", targetItems.get(i));
            result.put("lcs", current);
            results.add(result);
            if (current.length > results.get(bestMatchIndex).get("lcs").toString().length()) bestMatchIndex = i;
        }
        Map<String, Object> finalResult = new HashMap<>();
        finalResult.put("allLCS", results);
        finalResult.put("bestMatch", results.get(bestMatchIndex));
        finalResult.put("bestMatchIndex", bestMatchIndex);
        return finalResult;
    }

    public void getFilesByShareUrl(int shareIndex, String shareInfo, List<Item> videos, List<Item> subtitles) throws Exception {
        ShareData shareData = getShareData(shareInfo, "");
        if (shareData == null) return;
        getShareToken(shareData);
        if (!this.shareTokenCache.containsKey(shareData.getShareId())) return;
        listFile(shareIndex, shareData, videos, subtitles, shareData.getShareId(), shareData.getFolderId(), 1);
        if (!subtitles.isEmpty()) {
            for (Item video : videos) {
                Map<String, Object> matchSubtitle = findBestLCS(video, subtitles);
                if (matchSubtitle.get("bestMatch") != null) {
                    // 老版此处把 Map 强转 String 会抛 ClassCastException, 改存匹配字幕名
                    Object target = ((Map<?, ?>) matchSubtitle.get("bestMatch")).get("target");
                    if (target instanceof Item) video.setSubtitle(((Item) target).getName());
                }
            }
        }
    }

    private String getDownload(String shareId, String fileId) throws Exception {
        Http.Res result = Http.get("https://cloud.189.cn/api/portal/getNewVlcVideoPlayUrl.action?shareId=" + shareId + "&dt=1&fileId=" + fileId + "&type=4&key=noCache", new HashMap<>(), getHeaders());
        JsonObject res = safeObject(result.body);
        if (res.get("res_code") != null && res.get("res_code").getAsInt() == 0) {
            if (res.get("normal") != null) {
                String normal = res.getAsJsonObject("normal").get("url").getAsString();
                SpiderDebug.log("获取天翼下载地址成功:" + normal);
                return normal;
            }
        } else if (res.get("errorCode") != null && res.get("errorCode").getAsString().equals("InvalidSessionKey")) {
            SpiderDebug.log("天意cookie 过期，刷新cookie。。。。");
            handler.refreshCookie();
            SpiderDebug.log("重试下载。。。。");
            // 老版递归结果未 return, 此处补上
            return getDownload(shareId, fileId);
        }
        return "";
    }

    // ---------- bean.tianyi 内联 ----------
    public static class ShareData {
        private String shareId;
        private String folderId;
        private String sharePwd;
        private String fileId;
        private Integer shareMode;
        private Boolean isFolder;

        public ShareData(String shareId, String folderId) {
            this.shareId = shareId;
            this.folderId = folderId;
        }

        public String getFileId() { return fileId; }
        public void setFileId(String fileId) { this.fileId = fileId; }
        public Integer getShareMode() { return shareMode; }
        public void setShareMode(Integer shareMode) { this.shareMode = shareMode; }
        public Boolean getFolder() { return isFolder; }
        public void setFolder(Boolean folder) { isFolder = folder; }
        public String getSharePwd() { return sharePwd; }
        public void setSharePwd(String sharePwd) { this.sharePwd = sharePwd; }
        public String getShareId() { return shareId; }
        public void setShareId(String shareId) { this.shareId = shareId; }
        public String getFolderId() { return folderId; }
        public void setFolderId(String folderId) { this.folderId = folderId; }
    }

    public static class Item {
        private String fileId = "";
        private String shareId = "";
        private String name = "";
        private Double size = 0d;
        private String parent = "";
        private int shareIndex = 0;
        private String subtitle;

        public static Item objectFrom(JsonObject json, String shareId, int shareIndex) {
            Item item = new Item();
            item.fileId = json.get("id") != null ? json.get("id").getAsString() : "";
            item.shareId = shareId;
            item.shareIndex = shareIndex;
            item.name = json.get("name") != null ? json.get("name").getAsString() : "";
            item.size = json.get("size") != null ? json.get("size").getAsDouble() : 0d;
            return item;
        }

        public String getFileExtension() {
            String[] arr = name.split("\\.");
            return arr[arr.length - 1];
        }

        public String getSubtitle() { return subtitle; }
        public void setSubtitle(String subtitle) { this.subtitle = subtitle; }
        public String getFileId() { return fileId.isEmpty() ? "" : fileId; }
        public String getName() { return name.isEmpty() ? "" : name; }
        public String getParent() { return parent.isEmpty() ? "" : "[" + parent + "]"; }
        public int getShareIndex() { return shareIndex; }

        public String getDisplayName(String typeName) {
            String display = getName();
            if (typeName.equals("电视剧")) {
                display = display.replaceAll("\\." + getFileExtension(), "");
                for (String s : new String[]{"4k", "4K"}) display = display.replaceAll(s, "");
                display = Pattern.compile("/\\.S01E(.*?)\\./").matcher(display).find() ? display.split("/\\.S01E(.*?)\\./")[1] : display;
                String[] numbers = display.split("\\d+");
                if (numbers.length > 0) display = numbers[0];
            }
            return display + " " + getSize(size);
        }

        public String getEpisodeUrl(String typeName) {
            return getDisplayName(typeName) + "$" + encodeParam(getFileId(), shareId);
        }
    }

    static class User {
        @SerializedName("cookie")
        private String cookie;

        User(String cookie) { this.cookie = cookie; }
        String getCookie() { return cookie; }
        void setCookie(String cookie) { this.cookie = cookie; }
        void clean() { this.cookie = ""; }
    }

    static class Cache {
        @SerializedName("user")
        private User user;

        static Cache objectFrom(String str) {
            SpiderDebug.log("Cache.objectFrom: " + str);
            try {
                Cache item = new Gson().fromJson(str, Cache.class);
                return item == null ? new Cache() : item;
            } catch (Exception e) {
                return new Cache();
            }
        }

        User getUser() { return user == null ? new User("") : user; }

        void setTianyiUser(User user) {
            this.user = user;
            String text = toString();
            new Thread(() -> Path.write(new File(Path.tv(), "tianyi"), text.getBytes(StandardCharsets.UTF_8))).start();
        }

        @Override
        public String toString() {
            return new Gson().toJson(this);
        }
    }

    // ---------- TianYiHandler 内联 (去掉扫码/弹窗 UI) ----------
    static class Handler {
        static final String API_URL = "https://open.e.189.cn";
        private Cache cache;
        private final SimpleCookieJar cookieJar = new SimpleCookieJar();
        private String indexUrl = "";

        private static class Loader {
            static volatile Handler INSTANCE = new Handler();
        }

        static Handler get() { return Loader.INSTANCE; }

        private Handler() {
            cache = Cache.objectFrom(Path.read(getCache()));
        }

        File getCache() { return new File(Path.tv(), "tianyi"); }
        SimpleCookieJar getCookieJar() { return cookieJar; }
        void setCookie(JsonObject obj) { cookieJar.setGlobalCookie(obj); }
        void cleanCookie() { cache.setTianyiUser(new User("")); }

        void init() {
            String user = cache.getUser().getCookie();
            if (isNotBlank(user)) {
                JsonObject obj = safeObject(user);
                String username = obj.has("username") ? obj.get("username").getAsString() : "";
                String password = obj.has("password") ? obj.get("password").getAsString() : "";
                if (isBlank(username) || isBlank(password)) {
                    SpiderDebug.log("天翼缓存账号为空, 请通过 ext 传入 username/password (弹窗输入已去掉)");
                    return;
                }
                loginWithPassword(username, password);
            } else {
                SpiderDebug.log("天翼无缓存账号, 请通过 ext 传入 username/password (扫码/弹窗已去掉)");
            }
        }

        private Map<String, String> getHeader(String url) {
            Map<String, String> headers = new HashMap<>();
            headers.put("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/91.0.4472.124 Safari/537.36");
            headers.put("Cookie", cookieJar.loadForRequest(url));
            return headers;
        }

        void refreshCookie() throws IOException {
            String url = "https://cloud.189.cn/api/portal/loginUrl.action?redirectURL=https%3A%2F%2Fcloud.189.cn%2Fweb%2Fredirect.html&defaultSaveName=3&defaultSaveNameCheck=uncheck&browserId=16322f24d9405fb83331c3f6ce971b53";
            String index = Http.getLocation(url, getHeader(url));
            SpiderDebug.log("unifyAccountLogin：" + index);
            Map<String, List<String>> resHeaderMap = Http.getLocationHeader(index, getHeader(index));
            saveCookie(Http.header(resHeaderMap, "Set-Cookie"), index);
            indexUrl = Http.header(resHeaderMap, "Location").get(0);
            SpiderDebug.log("callbackUnify: " + indexUrl);
            Map<String, List<String>> callbackUnify = Http.getLocationHeader(indexUrl, getHeader(indexUrl));
            saveCookie(Http.header(callbackUnify, "Set-Cookie"), indexUrl);
            SpiderDebug.log("refreshCookie header：" + new Gson().toJson(callbackUnify));
        }

        private void saveCookie(List<String> cookie, String url) {
            if (cookie != null && !cookie.isEmpty()) cookieJar.saveFromResponse(url, cookie);
        }

        void loginWithPassword(String uname, String passwd) {
            try {
                JsonObject encryptConf = getEncryptConf();
                String pubKey = encryptConf.getAsJsonObject("data").get("pubKey").getAsString();
                String[] params = getLoginParams();
                Map<String, String> headers = buildLoginHeaders(params[0], params[1]);
                String[] config = getAppConfig(headers);
                String[] credentials = encryptCredentials(uname, passwd, pubKey);
                Http.Res loginResult = submitLogin(headers, config, credentials);
                processLoginResult(loginResult);
                JsonObject obj = new JsonObject();
                obj.addProperty("username", uname);
                obj.addProperty("password", passwd);
                cache.setTianyiUser(new User(new Gson().toJson(obj)));
            } catch (Exception e) {
                SpiderDebug.log("登录失败: " + e.getMessage());
            }
        }

        private JsonObject getEncryptConf() throws Exception {
            String url = API_URL + "/api/logbox/config/encryptConf.do?appId=cloud";
            return safeObject(Http.postForm(url, new HashMap<>(), getHeader(url)).body);
        }

        /** 返回 {lt, reqId} */
        private String[] getLoginParams() throws Exception {
            String url = "https://cloud.189.cn/api/portal/loginUrl.action?redirectURL=https://cloud.189.cn/web/redirect.html?returnURL=/main.action";
            Map<String, List<String>> resHeaderMap = Http.getLocationHeader(url, getHeader(url));
            String redUrl = Http.header(resHeaderMap, "Location").get(0);
            resHeaderMap = Http.getLocationHeader(redUrl, getHeader(redUrl));
            HttpUrl httpUrl = HttpUrl.parse(Http.header(resHeaderMap, "Location").get(0));
            return new String[]{httpUrl.queryParameter("lt"), httpUrl.queryParameter("reqId")};
        }

        private Map<String, String> buildLoginHeaders(String lt, String reqId) {
            Map<String, String> headers = new HashMap<>(getHeader(API_URL));
            headers.put("Content-Type", "application/x-www-form-urlencoded");
            headers.put("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:74.0) Gecko/20100101 Firefox/76.0");
            headers.put("Referer", "https://open.e.189.cn/");
            headers.put("Lt", lt);
            headers.put("Reqid", reqId);
            return headers;
        }

        /** 返回 {returnUrl, paramId} */
        private String[] getAppConfig(Map<String, String> headers) throws Exception {
            Map<String, String> data = new HashMap<>();
            data.put("version", "2.0");
            data.put("appKey", "cloud");
            Http.Res result = Http.postForm(API_URL + "/api/logbox/oauth2/appConf.do", data, headers);
            JsonObject dataObj = safeObject(result.body).getAsJsonObject("data");
            return new String[]{dataObj.get("returnUrl").getAsString(), dataObj.get("paramId").getAsString()};
        }

        private String[] encryptCredentials(String uname, String passwd, String pubKey) throws Exception {
            SpiderDebug.log("pubKey: " + pubKey);
            PublicKey publicKey = KeyFactory.getInstance("RSA")
                    .generatePublic(new X509EncodedKeySpec(Base64.getMimeDecoder().decode(pubKey)));
            return new String[]{encryptRSA(uname, publicKey), encryptRSA(passwd, publicKey)};
        }

        private String encryptRSA(String data, PublicKey publicKey) throws Exception {
            Cipher cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding");
            cipher.init(Cipher.ENCRYPT_MODE, publicKey);
            byte[] encrypted = cipher.doFinal(data.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : encrypted) hex.append(String.format("%02x", b));
            return hex.toString().toUpperCase();
        }

        private Http.Res submitLogin(Map<String, String> headers, String[] config, String[] credentials) throws Exception {
            Map<String, String> data = new HashMap<>();
            data.put("appKey", "cloud");
            data.put("version", "2.0");
            data.put("accountType", "02");
            data.put("validateCode", "");
            data.put("returnUrl", config[0]);
            data.put("paramId", config[1]);
            data.put("captchaToken", "");
            data.put("dynamicCheck", "FALSE");
            data.put("clientType", "1");
            data.put("cb_SaveName", "3");
            data.put("isOauth2", "false");
            data.put("userName", "{NRP}" + credentials[0]);
            data.put("password", "{NRP}" + credentials[1]);
            return Http.postForm(API_URL + "/api/logbox/oauth2/loginSubmit.do", data, headers);
        }

        private void processLoginResult(Http.Res result) throws Exception {
            saveCookie(result.header("Set-Cookie"), API_URL + "/api/logbox/oauth2/loginSubmit.do");
            String toUrl = safeObject(result.body).get("toUrl").getAsString();
            Map<String, List<String>> okResult = Http.getLocationHeader(toUrl, getHeader(toUrl));
            saveCookie(Http.header(okResult, "Set-Cookie"), toUrl);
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
        private static final OkHttpClient NO_REDIRECT = CLIENT.newBuilder()
                .followRedirects(false).followSslRedirects(false).build();

        static class Res {
            final int code;
            final String body;
            final Map<String, List<String>> headers;

            Res(int code, String body, Map<String, List<String>> headers) {
                this.code = code;
                this.body = body == null ? "" : body;
                this.headers = headers == null ? Collections.emptyMap() : headers;
            }

            List<String> header(String name) {
                return Http.header(headers, name);
            }
        }

        static List<String> header(Map<String, List<String>> headers, String name) {
            if (headers == null) return null;
            for (Map.Entry<String, List<String>> e : headers.entrySet()) {
                if (e.getKey() != null && e.getKey().equalsIgnoreCase(name)) return e.getValue();
            }
            return null;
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

        static Res postForm(String url, Map<String, String> params, Map<String, String> header) {
            FormBody.Builder form = new FormBody.Builder();
            if (params != null) for (Map.Entry<String, String> e : params.entrySet()) form.add(e.getKey(), e.getValue() == null ? "" : e.getValue());
            return execute(new Request.Builder().url(url).headers(headers(header)).post(form.build()).build());
        }

        static Map<String, List<String>> getLocationHeader(String url, Map<String, String> header) throws IOException {
            try (okhttp3.Response response = NO_REDIRECT.newCall(new Request.Builder().url(url).headers(headers(header)).build()).execute()) {
                return response.headers().toMultimap();
            }
        }

        static String getLocation(String url, Map<String, String> header) throws IOException {
            List<String> location = header(getLocationHeader(url, header), "Location");
            return location == null || location.isEmpty() ? null : location.get(0);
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

    static String getSize(double size) {
        if (size <= 0) return "";
        if (size > 1024 * 1024 * 1024 * 1024.0) return String.format(Locale.getDefault(), "%.2f%s", size / (1024 * 1024 * 1024 * 1024.0), "TB");
        if (size > 1024 * 1024 * 1024.0) return String.format(Locale.getDefault(), "%.2f%s", size / (1024 * 1024 * 1024.0), "GB");
        if (size > 1024 * 1024.0) return String.format(Locale.getDefault(), "%.2f%s", size / (1024 * 1024.0), "MB");
        return String.format(Locale.getDefault(), "%.2f%s", size / 1024.0, "KB");
    }

    static class LcsResult {
        final int length;
        final String sequence;
        final int offset;

        LcsResult(int length, String sequence, int offset) {
            this.length = length;
            this.sequence = sequence;
            this.offset = offset;
        }
    }

    static LcsResult lcs(String str1, String str2) {
        if (str1 == null || str2 == null) return new LcsResult(0, "", 0);
        StringBuilder sequence = new StringBuilder();
        int[][] num = new int[str1.length()][str2.length()];
        int maxlen = 0;
        int lastSubsBegin = 0;
        for (int i = 0; i < str1.length(); i++) {
            for (int j = 0; j < str2.length(); j++) {
                if (str1.charAt(i) != str2.charAt(j)) {
                    num[i][j] = 0;
                } else {
                    num[i][j] = (i == 0 || j == 0) ? 1 : 1 + num[i - 1][j - 1];
                    if (num[i][j] > maxlen) {
                        maxlen = num[i][j];
                        int thisSubsBegin = i - num[i][j] + 1;
                        if (lastSubsBegin == thisSubsBegin) {
                            sequence.append(str1.charAt(i));
                        } else {
                            sequence = new StringBuilder(str1.substring(lastSubsBegin = thisSubsBegin, i + 1));
                        }
                    }
                }
            }
        }
        return new LcsResult(maxlen, sequence.toString(), lastSubsBegin);
    }
}
