package com.github.catvod.spider;

import java.io.File;
import com.github.catvod.bean.Vod;
import com.github.catvod.crawler.SpiderDebug;
import java.io.File;
import com.github.catvod.utils.Json;
import java.io.File;
import com.github.catvod.utils.Path;
import java.io.File;
import com.google.gson.Gson;
import java.io.File;
import com.google.gson.JsonArray;
import java.io.File;
import com.google.gson.JsonElement;
import java.io.File;
import com.google.gson.JsonObject;
import java.io.File;
import com.google.gson.annotations.SerializedName;

import java.io.File;
import java.net.URLEncoder;
import java.io.File;
import java.nio.charset.Charset;
import java.io.File;
import java.security.MessageDigest;
import java.io.File;
import java.util.ArrayList;
import java.io.File;
import java.util.Arrays;
import java.io.File;
import java.util.Base64;
import java.io.File;
import java.util.LinkedHashMap;
import java.io.File;
import java.util.List;
import java.io.File;
import java.util.Locale;
import java.io.File;
import java.util.Map;
import java.io.File;
import java.util.concurrent.ConcurrentHashMap;
import java.io.File;
import java.util.regex.Matcher;
import java.io.File;
import java.util.regex.Pattern;

import java.io.File;
import okhttp3.FormBody;
import java.io.File;
import okhttp3.Headers;
import java.io.File;
import okhttp3.OkHttpClient;
import java.io.File;
import okhttp3.Request;
import java.io.File;
import okhttp3.Response;

/**
 * 百度网盘分享解析（原 api/BaiduDrive.kt，Kotlin 翻 Java）。
 * 移植说明（老版 API -> 新版 FongMi API）：api/bean 子包不进 jar，故本类移到 spider 包，
 * bean/BD/Cache 与 bean/yun/User 内联为静态内部类；OkHttp.string/post/getLocation 用 okhttp3 复刻老语义
 * （GET 参数原样拼接不编码、POST 为 form）；Notify/Launcher/ProxyServer 去掉，
 * 播放代理改由 BaiDuPan 实例 proxy()+proxyUrl() 承接；扫码登录 UI（BaiDuYunHandler.startScan）去掉，
 * cookie 改由 ext 传入（setCookie）或读 Path.tv("bd") 缓存文件（格式同老版 {"user":{"cookie":"..."}}）。
 * 原作者注释见 BaiDuPan（ColaMint & Adam & FongMi）。
 */
public class BaiduDrive {

    private static final Map<String, String> cache = new ConcurrentHashMap<>();

    private static final Map<String, String> headers = new LinkedHashMap<>();
    static {
        headers.put("User-Agent", "Mozilla/5.0 (Linux; Android 12; SM-X800) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/101.0.4951.40 Safari/537.36");
        headers.put("Accept", "application/json, text/plain, */*");
        headers.put("Content-Type", "application/x-www-form-urlencoded");
        headers.put("Origin", "https://pan.baidu.com");
        headers.put("Referer", "https://pan.baidu.com/");
    }

    // 老版 Util.MEDIA，新版 Util 无此常量，类内复刻
    private static final List<String> MEDIA = Arrays.asList("mp4", "mkv", "wmv", "flv", "avi", "iso", "mpg", "ts", "mp3", "aac", "flac", "m4a", "ape", "ogg");

    //是否删除过文件标志
    private static int deleteTag = 0;
    private static final String saveDirName = "TVBOX_BD";

    private static String cookies = loadCachedCookie();

    private static final String apiHost = "https://pan.baidu.com";
    private static final List<String> displayName = List.of("BD原画");

    private static final OkHttpClient client = new OkHttpClient();

    private BaiduDrive() {
    }

    public static void setCookie(String extend) {
        if (extend == null || extend.isEmpty()) return;
        cookies = extend;
    }

    /** 老版 BaiDuYunHandler.get().token：读 Path.tv("bd") 缓存文件里的 cookie。 */
    private static String loadCachedCookie() {
        try {
            String cookie = Cache.objectFrom(Path.read(new File(Path.tv(), "bd"))).getUser().getCookie();
            return cookie == null ? "" : cookie;
        } catch (Exception e) {
            return "";
        }
    }

    /** Pair 替代 Kotlin Pair。 */
    static class Pair<A, B> {
        final A first;
        final B second;

        Pair(A first, B second) {
            this.first = first;
            this.second = second;
        }
    }

    public static Pair<List<String>, List<String>> processShareLinks(List<String> urls) {
        //首先确保cookie不为空（老版为空时走扫码登录，新版无扫码 UI，cookie 需由 ext 或缓存文件提供）
        if (cookies.isEmpty()) {
            cookies = loadCachedCookie();
            if (cookies.isEmpty()) SpiderDebug.log("百度网盘 cookie 为空，请在 ext 传入或放置 bd 缓存文件");
        }
        if (urls.isEmpty()) return new Pair<>(List.of(), List.of());

        List<Pair<List<String>, List<String>>> results = new ArrayList<>();
        for (String url : urls) results.add(processSingleLink(url));

        List<String> names = new ArrayList<>();
        List<String> allVideos = new ArrayList<>();
        for (Pair<List<String>, List<String>> result : results) {
            if (result != null) {
                names.addAll(displayName);
                allVideos.add(String.join("#", result.first));
                //allVideos.add(String.join("#", result.second));
            }
        }
        return new Pair<>(names, allVideos);
    }

    private static Pair<List<String>, List<String>> processSingleLink(String url) {
        try {
            Map<String, String> urlInfo = parseShareUrl(url);
            if (urlInfo.containsKey("error")) return null;

            Map<String, String> tokenInfo = getShareToken(urlInfo);
            if (tokenInfo != null && tokenInfo.containsKey("error")) {
                SpiderDebug.log("该分享已被取消，无法访问");
                // 老版 Notify.show 弹窗提示新版不存在，仅保留日志
                throw new RuntimeException("该分享已被取消，无法访问");
            }

            return getAllVideos(tokenInfo);
        } catch (Exception e) {
            e.printStackTrace();
            return null;
        }
    }

    private static Map<String, String> parseShareUrl(String url) throws Exception {
        String lurl = url;
        if (url.contains("提取码")) lurl = url.replace("提取码:", "?pwd=");

        if (!url.contains("/share/")) {
            String response = getLocation(url, headers);
            lurl = response == null ? "" : response;
        }

        Map<String, List<String>> queryParams = parseQueryParams(lurl);
        String finalUrl = url.contains("/share/") ? url.replace("share/init?surl=", "s/1") : url;

        Map<String, String> map = new LinkedHashMap<>();
        map.put("url", finalUrl);
        map.put("surl", firstOrEmpty(queryParams.get("surl")));
        map.put("pwd", firstOrEmpty(queryParams.get("pwd")));
        return map;
    }

    private static Map<String, String> getShareToken(Map<String, String> urlInfo) {
        Map<String, String> data = Map.of("pwd", urlInfo.getOrDefault("pwd", ""));

        String body = postForm(apiHost + "/share/verify?t=" + System.currentTimeMillis()
                + "&surl=" + urlInfo.getOrDefault("surl", ""), data, headers);

        JsonObject json = safeObject(body);
        JsonElement randskEl = json.get("randsk");
        if (randskEl == null || randskEl.isJsonNull()) return Map.of("error", "获取randsk失败");
        String randsk = randskEl.getAsString();

        String yurl = urlInfo.getOrDefault("url", "");
        String[] parts = yurl.split("s/");
        yurl = parts[parts.length - 1].split("\\?")[0];

        Map<String, String> map = new LinkedHashMap<>();
        map.put("yurl", yurl);
        map.put("randsk", randsk);
        map.put("surl", urlInfo.getOrDefault("surl", ""));
        return map;
    }

    private static Pair<List<String>, List<String>> getAllVideos(Map<String, String> tokenInfo) {
        List<String> videos = new ArrayList<>();
        List<String> avideos = new ArrayList<>();
        java.util.Set<String> seenFolders = new java.util.HashSet<>();
        List<Map<String, Object>> pendingFolders = new ArrayList<>();

        try {
            // 处理根目录
            int currentPage = 1;
            String uk = "";
            String shareid = "";

            while (true) {
                Map<String, Object> rootFolder = new LinkedHashMap<>();
                rootFolder.put("surl", tokenInfo.get("surl"));
                rootFolder.put("randsk", tokenInfo.get("randsk"));
                rootFolder.put("page", currentPage);
                rootFolder.put("is_root", true);

                JsonObject data = getFolderContents(rootFolder);
                JsonArray items = data != null && data.has("list") && data.get("list").isJsonArray()
                        ? data.getAsJsonArray("list") : null;
                if (items == null || items.isEmpty()) break;

                // 第一页获取uk和shareid
                if (currentPage == 1) {
                    uk = data.has("uk") ? data.get("uk").toString() : "";
                    shareid = data.has("share_id") ? data.get("share_id").toString() : "";
                    if (uk.isEmpty() || shareid.isEmpty()) return new Pair<>(List.of(), List.of());
                }

                // 处理items
                for (JsonElement el : items) {
                    JsonObject item = el.getAsJsonObject();
                    if (item.get("isdir").getAsInt() == 1) {
                        String folderPath = "/sharelink" + uk + "-" + item.get("fs_id").getAsString()
                                + "/" + item.get("server_filename").getAsString();
                        if (!seenFolders.contains(folderPath)) {
                            seenFolders.add(folderPath);
                            Map<String, Object> folder = new LinkedHashMap<>();
                            folder.put("surl", tokenInfo.get("surl"));
                            folder.put("randsk", tokenInfo.get("randsk"));
                            folder.put("uk", uk);
                            folder.put("shareid", shareid);
                            folder.put("dir", folderPath);
                            folder.put("page", 1);
                            pendingFolders.add(folder);
                        }
                    } else if (isVideoFile(item.get("server_filename").getAsString())) {
                        addVideo(item, uk, shareid, tokenInfo, avideos, videos);
                    }
                }

                if (items.size() < 9999) break;
                currentPage++;
            }

            // 处理子文件夹
            while (!pendingFolders.isEmpty()) {
                List<Map<String, Object>> currentBatch = new ArrayList<>(pendingFolders);
                pendingFolders.clear();

                List<JsonObject> results = new ArrayList<>();
                for (Map<String, Object> folderInfo : currentBatch) results.add(getFolderContents(folderInfo));

                for (int i = 0; i < results.size(); i++) {
                    JsonObject result = results.get(i);
                    Map<String, Object> folderInfo = currentBatch.get(i);
                    JsonArray items = result != null && result.has("list") && result.get("list").isJsonArray()
                            ? result.getAsJsonArray("list") : null;
                    if (items == null) continue;

                    for (JsonElement el : items) {
                        JsonObject item = el.getAsJsonObject();
                        if (item.get("isdir").getAsInt() == 1) {
                            String folderPath = item.has("path") ? item.get("path").getAsString() : "";
                            if (!seenFolders.contains(folderPath)) {
                                seenFolders.add(folderPath);
                                Map<String, Object> folder = new LinkedHashMap<>();
                                folder.put("surl", tokenInfo.get("surl"));
                                folder.put("randsk", tokenInfo.get("randsk"));
                                folder.put("uk", folderInfo.get("uk"));
                                folder.put("shareid", folderInfo.get("shareid"));
                                folder.put("dir", folderPath);
                                folder.put("page", 1);
                                pendingFolders.add(folder);
                            }
                        } else if (isVideoFile(item.get("server_filename").getAsString())) {
                            addVideo(item, String.valueOf(folderInfo.get("uk")),
                                    String.valueOf(folderInfo.get("shareid")), tokenInfo, avideos, videos);
                        }
                    }

                    if (items.size() >= 9999) {
                        Map<String, Object> next = new LinkedHashMap<>(folderInfo);
                        next.put("page", ((Number) folderInfo.get("page")).intValue() + 1);
                        pendingFolders.add(next);
                    }
                }
            }

            return new Pair<>(avideos, videos);
        } catch (Exception e) {
            e.printStackTrace();
            return new Pair<>(List.of(), List.of());
        }
    }

    private static boolean isVideoFile(String string) {
        int idx = string.lastIndexOf('.');
        String ext = idx >= 0 ? string.substring(idx + 1) : string;
        return MEDIA.contains(ext.toLowerCase(Locale.ROOT));
    }

    private static void addVideo(JsonObject item, String uk, String shareid,
                                 Map<String, String> tokenInfo,
                                 List<String> avideos, List<String> videos) {
        String sizeStr = formatSize(item.get("size").getAsLong());
        JsonElement name = item.get("server_filename");

        JsonObject originalData = new JsonObject();
        originalData.addProperty("uk", uk);
        originalData.addProperty("shareid", shareid);
        originalData.add("fid", item.get("fs_id"));
        originalData.addProperty("randsk", tokenInfo.get("randsk"));
        originalData.add("pname", name);
        originalData.addProperty("qtype", "original");

        JsonObject previewData = new JsonObject();
        previewData.addProperty("uk", uk);
        previewData.add("fid", item.get("fs_id"));
        previewData.addProperty("shareid", shareid);
        previewData.addProperty("surl", tokenInfo.get("yurl"));
        previewData.add("pname", name);
        previewData.addProperty("qtype", "preview");

        // 老版 name 是 JsonElement，拼进剧集名时带引号，保持原样
        avideos.add("[" + sizeStr + "]" + name + "$"
                + Base64.getEncoder().encodeToString(new Gson().toJson(originalData).getBytes(Charset.defaultCharset())));
        videos.add("[" + sizeStr + "]" + name + "$"
                + Base64.getEncoder().encodeToString(new Gson().toJson(previewData).getBytes(Charset.defaultCharset())));
    }

    private static JsonObject getFolderContents(Map<String, Object> folderInfo) throws Exception {
        Map<String, String> params = new LinkedHashMap<>();
        if (folderInfo.containsKey("dir")) {
            params.put("uk", String.valueOf(folderInfo.get("uk")));
            params.put("shareid", String.valueOf(folderInfo.get("shareid")));
            params.put("page", String.valueOf(folderInfo.get("page")));
            params.put("num", "9999");
            params.put("dir", URLEncoder.encode(String.valueOf(folderInfo.get("dir")), Charset.defaultCharset().name()));
            params.put("desc", "0");
            params.put("order", "name");
        } else {
            params.put("page", String.valueOf(folderInfo.get("page")));
            params.put("num", "9999");
            params.put("shorturl", String.valueOf(folderInfo.get("surl")));
            params.put("root", "1");
            params.put("desc", "0");
            params.put("order", "name");
        }

        Map<String, String> tempHeader = new LinkedHashMap<>(headers);
        tempHeader.put("Cookie", "BDCLND=" + folderInfo.get("randsk"));
        return safeObject(get(apiHost + "/share/list", params, tempHeader));
    }

    private static Map<String, List<String>> parseQueryParams(String url) {
        int q = url.indexOf('?');
        String query = q >= 0 ? url.substring(q + 1) : url;
        int hash = query.indexOf('#');
        if (hash >= 0) query = query.substring(0, hash);
        Map<String, List<String>> map = new LinkedHashMap<>();
        for (String part : query.split("&")) {
            String[] kv = part.split("=", 2);
            if (kv.length == 2) map.put(kv[0], List.of(kv[1])); // 无 '=' 的片段安全跳过
        }
        return map;
    }

    private static String formatSize(long bytes) {
        if (bytes <= 0) return "0 B";
        String[] units = {"B", "KB", "MB", "GB", "TB"};
        int digitGroups = (int) (Math.log10(bytes) / Math.log10(1024));
        return String.format(Locale.ROOT, "%.1f %s", bytes / Math.pow(1024, digitGroups), units[digitGroups]);
    }

    public static String getBdUid() {
        if (cache.containsKey("uid")) return cache.get("uid");
        Map<String, String> tempHeader = new LinkedHashMap<>(headers);
        tempHeader.put("Cookie", cookies);
        try {
            String response = get(
                    "https://mbd.baidu.com/userx/v1/info/get?appname=baiduboxapp&fields=%20%20%20%20%20%20%20%20%5B%22bg_image%22,%22member%22,%22uid%22,%22avatar%22,%20%22avatar_member%22%5D&client&clientfrom&lang=zh-cn&tpl&ttt",
                    Map.of(), tempHeader);

            JsonObject responseJson = safeObject(response);
            JsonObject user = responseJson.getAsJsonObject("data");
            JsonObject fields = user == null ? null : user.getAsJsonObject("fields");
            String uidValue = fields != null && fields.has("uid") ? fields.get("uid").getAsString() : null;

            if (uidValue != null) {
                cache.put("uid", uidValue);
                return uidValue;
            }
            throw new Exception("Failed to retrieve UID from Baidu Drive.");
        } catch (Exception e) {
            SpiderDebug.log("获取百度网盘用户ID失败: " + e.getMessage());
            return "";
        }
    }

    public static Pair<String, String> _getSign(JsonObject videoData) {
        Map<String, String> tempHeader = new LinkedHashMap<>(headers);
        tempHeader.put("Cookie", cookies);
        String response = get(apiHost + "/share/tplconfig", Map.of(
                "surl", videoData.get("surl").getAsString(),
                "fields", "cfrom_id,Espace_info,card_info,sign,timestamp"), tempHeader);
        try {
            JsonObject data = safeObject(response).getAsJsonObject("data");
            return new Pair<>(data.get("sign").getAsString(), data.get("timestamp").getAsString());
        } catch (Exception e) {
            return new Pair<>("", "");
        }
    }

    public static String _getDownloadUrl(JsonObject videoData) {
        try {
            String cookie;
            String bdclnd = "BDCLND=" + videoData.get("randsk").getAsString();
            // 更新Cookie中的BDCLND值
            if (!cookies.contains("BDCLND")) {
                cookie = cookies + ";" + bdclnd;
            } else {
                String[] parts = cookies.split(";");
                for (int i = 0; i < parts.length; i++) {
                    if (parts[i].contains("BDCLND")) parts[i] = bdclnd;
                }
                cookie = String.join(";", parts);
            }

            Map<String, String> transferHeaders = new LinkedHashMap<>();
            transferHeaders.put("User-Agent", "Android");
            transferHeaders.put("Connection", "Keep-Alive");
            transferHeaders.put("Content-Type", "application/x-www-form-urlencoded");
            transferHeaders.put("Accept-Language", "zh-CN,zh;q=0.8");
            transferHeaders.put("charset", "UTF-8");
            transferHeaders.put("Referer", "https://pan.baidu.com");
            transferHeaders.put("Cookie", cookie);

            // 先清空文件夹在创建文件夹
            if (deleteTag == 0) {
                _deleteTransferFile("/" + saveDirName);
                //创建路径
                createSaveDir();
                deleteTag = 1;
            }

            String data = "from=" + videoData.get("uk").getAsString()
                    + "&shareid=" + videoData.get("shareid").getAsString()
                    + "&ondup=newcopy&path=/" + saveDirName
                    + "&fsidlist=[" + videoData.get("fid").getAsString() + "]";

            String to = "";
            for (int i = 1; i <= 30; i++) {
                String body = postForm(apiHost + "/share/transfer?" + data, Map.of(), transferHeaders);
                JsonObject result = safeObject(body);
                try {
                    to = result.getAsJsonObject("extra").getAsJsonArray("list")
                            .get(0).getAsJsonObject().get("to").getAsString();
                    if (!to.isEmpty()) {
                        SpiderDebug.log("成功转存文件到: " + to);
                        break;
                    }
                } catch (Exception e) {
                    SpiderDebug.log("解析转存响应出错: " + e.getMessage());
                }
            }

            if (to.isEmpty()) {
                SpiderDebug.log("转存文件失败，无法获取下载链接");
                return "";
            }

            Map<String, String> mediaInfoHeaders = new LinkedHashMap<>();
            mediaInfoHeaders.put("User-Agent", "netdisk;1.4.2;22021211RC;android-android;12;JSbridge4.4.0;jointBridge;1.1.0;");
            mediaInfoHeaders.put("Connection", "Keep-Alive");
            mediaInfoHeaders.put("Accept-Language", "zh-CN,zh;q=0.8");
            mediaInfoHeaders.put("charset", "UTF-8");
            mediaInfoHeaders.put("Cookie", cookie);

            Map<String, String> mediaInfoParams = new LinkedHashMap<>();
            mediaInfoParams.put("type", "M3U8_FLV_264_480");
            mediaInfoParams.put("path", "/" + to);
            mediaInfoParams.put("clienttype", "80");
            mediaInfoParams.put("origin", "dlna");

            String mediaInfoResponse = get(apiHost + "/api/mediainfo", mediaInfoParams, mediaInfoHeaders);
            JsonObject responseJson = safeObject(mediaInfoResponse);
            String downloadUrl = responseJson.getAsJsonObject("info").get("dlink").getAsString();
            SpiderDebug.log("获取到下载链接: " + downloadUrl);
            return downloadUrl;
        } catch (Exception e) {
            SpiderDebug.log("获取下载链接过程中出错: " + e.getMessage());
            e.printStackTrace();
            return "";
        }
    }

    public static Map<String, Object> getVideoUrl(JsonObject videoData, String flag) {
        try {
            String bdUid = getBdUid();
            SpiderDebug.log("获取百度网盘用户ID: " + bdUid);

            if (flag.contains("原画")) {
                Map<String, String> headersApp = Map.of("User-Agent", "netdisk;P2SP;2.2.91.136;android-android;");

                String downloadUrl = _getAppDownloadUrl(videoData);
                if (downloadUrl.isEmpty()) {
                    headersApp = Map.of("User-Agent",
                            "netdisk;1.4.2;22021211RC;android-android;12;JSbridge4.4.0;jointBridge;1.1.0;");
                    downloadUrl = _getDownloadUrl(videoData);
                }
                if (!downloadUrl.isEmpty()) {
                    Map<String, Object> result = new LinkedHashMap<>();
                    result.put("parse", "0");
                    result.put("url", downloadUrl);
                    result.put("header", headersApp);
                    return result;
                }
                return _handleError();
            } else {
                Pair<String, String> signTime = _getSign(videoData);
                if (signTime.first.isEmpty() || signTime.second.isEmpty()) return _handleError();
                List<String> plist = _getPlayList(videoData, signTime.first, signTime.second);
                Map<String, String> tempHeader = new LinkedHashMap<>(headers);
                tempHeader.put("Cookie", cookies);
                Map<String, Object> result = new LinkedHashMap<>();
                result.put("parse", "0");
                result.put("url", plist.get(0));
                result.put("header", tempHeader);
                return result;
            }
        } catch (Exception e) {
            SpiderDebug.log("获取播放链接失败: " + e.getMessage());
            return _handleError();
        }
    }

    private static String _getAppDownloadUrl(JsonObject videoData) {
        try {
            Map<String, String> appHeaders = new LinkedHashMap<>();
            appHeaders.put("User-Agent", "netdisk;P2SP;2.2.91.136;android-android;");
            appHeaders.put("Connection", "Keep-Alive");
            appHeaders.put("Accept-Language", "zh-CN,zh;q=0.8");
            appHeaders.put("charset", "UTF-8");
            appHeaders.put("cookie", cookies);

            String uid = getBdUid();
            long t = System.currentTimeMillis();
            Map<String, String> params = new LinkedHashMap<>();
            params.put("shareid", videoData.get("shareid").getAsString());
            params.put("uk", videoData.get("uk").getAsString());
            params.put("fid", videoData.get("fid").getAsString());
            params.put("sekey", unquote(videoData.get("randsk").getAsString()));
            params.put("origin", "dlna");
            params.put("devuid", "73CED981D0F186D12BC18CAE1684FFD5|VSRCQTF6W");
            params.put("clienttype", "1");
            params.put("channel", "android_12_zhao_bd-netdisk_1024266h");
            params.put("version", "11.30.2");
            params.put("time", String.valueOf(t));

            String randstr = sha1(sha1(findByRegex("BDUSS=(.+?);", cookies, 1))
                    + uid + "ebrcUYiuxaZv2XGu7KIYKxUrqfnOfpDF" + t + params.get("devuid")
                    + "11.30.2ae5821440fab5e1a61a025f014bd8972");
            params.put("rand", randstr);

            String response = get(apiHost + "/share/list", params, appHeaders);
            JsonObject json = safeObject(response);
            return json.getAsJsonArray("list").get(0).getAsJsonObject().get("dlink").getAsString();
        } catch (Exception e) {
            SpiderDebug.log("获取下载链接失败: " + e.getMessage());
            return "";
        }
    }

    private static List<String> _getPlayList(JsonObject videoData, String sign, String time) {
        List<String> plist = new ArrayList<>();
        for (String quality : getPlayFormatList()) {
            plist.add(apiHost + "/share/streaming?"
                    + "uk=" + videoData.get("uk").getAsString() + "&"
                    + "fid=" + videoData.get("fid").getAsString() + "&"
                    + "sign=" + sign + "&"
                    + "timestamp=" + time + "&"
                    + "shareid=" + videoData.get("shareid").getAsString() + "&"
                    + "type=M3U8_AUTO_" + quality.replace("P", ""));
        }
        return plist;
    }

    /** 创建保存目录 */
    public static Long createSaveDir() {
        if (cookies.isEmpty()) return null;
        Map<String, String> tempHeader = new LinkedHashMap<>(headers);
        tempHeader.put("Cookie", cookies);
        try {
            Map<String, String> listParams = new LinkedHashMap<>();
            listParams.put("dir", "/");
            listParams.put("order", "name");
            listParams.put("desc", "0");
            listParams.put("showempty", "0");
            listParams.put("web", "1");
            listParams.put("app_id", "250528");
            JsonObject json = safeObject(get(apiHost + "/api/list", listParams, tempHeader));

            if (json.get("errno").getAsInt() != 0) return null;

            for (JsonElement el : json.getAsJsonArray("list")) {
                JsonObject item = el.getAsJsonObject();
                if (item.get("isdir").getAsInt() == 1
                        && saveDirName.equals(item.get("server_filename").getAsString())) {
                    return item.get("fs_id").getAsLong();
                }
            }

            Map<String, String> createParams = new LinkedHashMap<>();
            createParams.put("path", "//" + saveDirName);
            createParams.put("isdir", "1");
            createParams.put("block_list", "[]");
            String body = postForm(apiHost + "/api/create?a=commit&bdstoken=" + getBdstoken()
                    + "&clienttype=0&app_id=250528&web=1&dp-logid=73131200762376420075",
                    createParams, tempHeader);
            return safeObject(body).get("fs_id").getAsLong();
        } catch (Exception e) {
            SpiderDebug.log("创建保存目录失败: " + e.getMessage());
            return null;
        }
    }

    public static String getBdstoken() {
        if (cache.containsKey("bdstoken")) return cache.get("bdstoken");
        Map<String, String> tempHeader = new LinkedHashMap<>(headers);
        tempHeader.put("Cookie", cookies);
        String userInfo = get(apiHost + "/api/gettemplatevariable?clienttype=0&app_id=250528&web=1"
                + "&fields=[\"bdstoken\",\"token\",\"uk\",\"isdocuser\",\"servertime\"]",
                Map.of(), tempHeader);
        JsonObject json = safeObject(userInfo);
        JsonObject result = json.has("result") && json.get("result").isJsonObject()
                ? json.getAsJsonObject("result") : null;
        String bdstoken = result != null && result.has("bdstoken")
                ? result.get("bdstoken").getAsString() : "";
        cache.put("bdstoken", bdstoken);
        return bdstoken;
    }

    private static void _deleteTransferFile(String filePath) {
        try {
            String url = apiHost + "/api/filemanager?async=2&onnest=fail&opera=delete&bdstoken="
                    + getBdstoken() + "&newVerify=1&clienttype=0&app_id=250528&web=1&dp-logid=39292100213290200076";
            Map<String, String> params = Map.of("filelist", "[\"" + filePath + "\"]");

            Map<String, String> delHeaders = new LinkedHashMap<>();
            delHeaders.put("User-Agent", "Android");
            delHeaders.put("Connection", "Keep-Alive");
            delHeaders.put("Accept-Encoding", "br,gzip");
            delHeaders.put("Content-Type", "application/x-www-form-urlencoded; charset=utf-8");
            delHeaders.put("Accept-Language", "zh-CN,zh;q=0.8");
            delHeaders.put("charset", "UTF-8");
            delHeaders.put("Cookie", cookies);

            Pair<Integer, String> response = postFormResult(url, params, delHeaders);
            SpiderDebug.log("删除文件响应: " + response.second);
            SpiderDebug.log("响应状态码: " + response.first);
        } catch (Exception e) {
            SpiderDebug.log("删除文件出错: " + e.getMessage());
            e.printStackTrace();
        }
    }

    private static String unquote(String encoded) {
        Matcher m = Pattern.compile("%([0-9A-Fa-f]{2})").matcher(encoded);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            m.appendReplacement(sb, Matcher.quoteReplacement(
                    String.valueOf((char) Integer.parseInt(m.group(1), 16))));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String sha1(String input) throws Exception {
        // 老版 Util.sha1Hex
        MessageDigest md = MessageDigest.getInstance("SHA-1");
        byte[] digest = md.digest(input.getBytes(Charset.defaultCharset()));
        StringBuilder sb = new StringBuilder();
        for (byte b : digest) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    private static Map<String, Object> _handleError() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("parse", "1");
        map.put("msg", "Error retrieving video URL");
        return map;
    }

    public static Vod getVod(String shareUrl) {
        Pair<List<String>, List<String>> pair = processShareLinks(List.of(shareUrl));
        List<String> froms = pair.first;
        List<String> urls = pair.second;
        // 老版 VodPlayBuilder：from 以 $$$ 连接、剧集以 # 连接（name$url），此处等价拼接
        List<String> playFroms = new ArrayList<>();
        List<String> playUrls = new ArrayList<>();
        for (int i = 0; i < froms.size(); i++) {
            playFroms.add(froms.get(i));
            playUrls.add(urls.get(i));
        }
        return Vod.create()
                .id(shareUrl)
                .pic("")
                .year("")
                .name("")
                .content("")
                .playFrom(String.join("$$$", playFroms))
                .playUrl(String.join("$$$", playUrls));
    }

    /** 新版 Vod 无 getter，detailContentVodPlayUrl 直接取播放串（等价老版 getVod().getVodPlayUrl()）。 */
    static String getPlayUrl(String shareUrl) {
        Pair<List<String>, List<String>> pair = processShareLinks(List.of(shareUrl));
        return String.join("$$$", pair.second);
    }

    public static String[] getPlayFormatList() {
        return new String[]{"1080P"};
    }

    // ---- HTTP 工具：复刻老版 net.OkHttp / OkRequest 语义（okhttp3 直连）----

    /** 老版 OkHttp.string(url, params, header)：GET，params 原样拼到 ? 后不编码。 */
    static String get(String url, Map<String, String> params, Map<String, String> header) {
        if (!url.startsWith("http")) return "";
        String full = url;
        if (params != null && !params.isEmpty()) {
            StringBuilder sb = new StringBuilder(url).append('?');
            for (Map.Entry<String, String> e : params.entrySet())
                sb.append(e.getKey()).append('=').append(e.getValue()).append('&');
            sb.setLength(sb.length() - 1);
            full = sb.toString();
        }
        try (Response response = client.newCall(new Request.Builder()
                .url(full).headers(Headers.of(header)).build()).execute()) {
            return response.body() == null ? "" : response.body().string();
        } catch (Exception e) {
            return "";
        }
    }

    /** 老版 OkHttp.post(url, params, header).body：form 表单 POST。 */
    static String postForm(String url, Map<String, String> params, Map<String, String> header) {
        return postFormResult(url, params, header).second;
    }

    static Pair<Integer, String> postFormResult(String url, Map<String, String> params, Map<String, String> header) {
        FormBody.Builder form = new FormBody.Builder();
        if (params != null) for (Map.Entry<String, String> e : params.entrySet()) form.add(e.getKey(), e.getValue());
        try (Response response = client.newCall(new Request.Builder()
                .url(url).headers(Headers.of(header)).post(form.build()).build()).execute()) {
            return new Pair<>(response.code(), response.body() == null ? "" : response.body().string());
        } catch (Exception e) {
            return new Pair<>(0, "");
        }
    }

    /** 老版 OkHttp.getLocation：不跟随重定向，取 Location 头。 */
    static String getLocation(String url, Map<String, String> header) throws Exception {
        OkHttpClient noRedirect = client.newBuilder()
                .followRedirects(false).followSslRedirects(false).build();
        try (Response response = noRedirect.newCall(new Request.Builder()
                .url(url).headers(Headers.of(header)).build()).execute()) {
            String location = response.header("location");
            return location != null ? location : response.header("Location");
        }
    }

    // ---- 小工具 ----

    private static JsonObject safeObject(String json) {
        JsonObject obj = Json.safeObject(Json.parse(json == null ? "" : json));
        return obj == null ? new JsonObject() : obj;
    }

    private static String firstOrEmpty(List<String> list) {
        return list == null || list.isEmpty() ? "" : list.get(0);
    }

    private static String findByRegex(String regex, String content, int group) {
        // 老版 Util.findByRegex
        Matcher m = Pattern.compile(regex).matcher(content == null ? "" : content);
        return m.find() ? m.group(group) : "";
    }

    // ---- bean 内联：原 bean/BD/Cache.java + bean/yun/User.java ----

    static class Cache {
        @SerializedName("user")
        private User user;

        static Cache objectFrom(String str) {
            Cache item = new Gson().fromJson(str, Cache.class);
            return item == null ? new Cache() : item;
        }

        User getUser() {
            return user == null ? new User("") : user;
        }

        void setUser(User user) {
            this.user = user;
            save();
        }

        void save() {
            // 老版 Init.execute 异步写文件；新版无 Init，直接同步写
            try {
                Path.write(new File(Path.tv(), "bd"), toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            } catch (Exception e) {
                SpiderDebug.log("百度缓存保存失败: " + e.getMessage());
            }
        }

        @Override
        public String toString() {
            return new Gson().toJson(this);
        }
    }

    static class User {
        @SerializedName("cookie")
        private String cookie;

        User(String cookie) {
            this.cookie = cookie;
        }

        String getCookie() {
            return cookie;
        }

        void setCookie(String cookie) {
            this.cookie = cookie;
        }

        static User objectFrom(String cookie) {
            return new User(cookie);
        }

        void clean() {
            this.cookie = "";
        }
    }
}
