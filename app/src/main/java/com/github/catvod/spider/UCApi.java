package com.github.catvod.spider;

import com.github.catvod.bean.Vod;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.utils.Crypto;
import com.github.catvod.utils.Path;
import com.github.catvod.utils.Response;
import com.google.gson.Gson;
import com.google.gson.JsonObject;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.net.URLEncoder;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * UC 网盘 Api, 由老版 com.github.catvod.api.UCApi + api/UCTokenHandler + bean/uc/* 移植:
 * 包名改到 spider (打包只带 spider 包), bean 与 TokenHandler 内联为静态内部类;
 * OkHttp/OkResult -> 类内 okhttp3 直连, Result -> Response, Util.MD5 -> Crypto.md5;
 * 扫码/弹窗登录 (Init/QRCode/AlertDialog) 新版无宿主 UI 已去掉, cookie 靠 ext 或 .uc 缓存,
 * UC Token 靠 .uctoken 缓存里的 refresh_token 刷新 (无缓存则走普通 cookie 下载);
 * 播放代理改实例 proxy(Map)+proxyUrl (builder 由 UC 注入), 单连接流式转发。
 */
public class UCApi {
    private String apiUrl = "https://pc-api.uc.cn/1/clouddrive/";
    private String cookie = "";
    private String cookieToken = "";
    private String ckey = "";
    private Map<String, Map<String, Object>> shareTokenCache = new HashMap<>();
    private String pr = "pr=UCBrowser&fr=pc&sys=darwin&ve=1.8.6&ut=Nk27FcCv6q1eo6rXz8QHR/nIG6qLA3jh7KdL+agFgcOvww==";
    private List<String> subtitleExts = Arrays.asList(".srt", ".ass", ".scc", ".stl", ".ttml");
    private Map<String, String> saveFileIdCaches = new HashMap<>();
    private String saveDirId = null;
    private final String saveDirName = "TV";
    private boolean isVip = false;
    private final Cache cache;
    private final Cache tokenCache;


    private String serviceTicket;
    private TokenHandler qrCodeHandler;

    private Map<String, String> getHeaders() {
        Map<String, String> headers = new HashMap<>();
        headers.put("User-Agent", "Mozilla/5.0 (Linux; Android 8.0.0; SM-G955U Build/R16NW) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/116.0.0.0 Mobile Safari/537.36");
        headers.put("Referer", "https://drive.uc.cn");
        headers.put("Content-Type", "application/json");
        headers.put("Cookie", cookie);
        //headers.put("Host", "drive-pc.quark.cn");
        return headers;
    }

    private Map<String, String> getWebHeaders() {
        Map<String, String> headers = new HashMap<>();
        headers.put("User-Agent", "Mozilla/5.0 (Linux; Android 8.0.0; SM-G955U Build/R16NW) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/116.0.0.0 Mobile Safari/537.36");
        headers.put("Referer", "https://drive.uc.cn");
        headers.put("Cookie", cookie);
        return headers;
    }

    /* cookieToken = qrCodeHandler.startUC_TOKENScan();
             SpiderDebug.log("扫码登录获取到的cookieToken: " + cookieToken);*/


    private UCApi() {
        qrCodeHandler = new TokenHandler();
        cache = Cache.objectFrom(Path.read(getCache()));
        tokenCache = Cache.objectFrom(Path.read(qrCodeHandler.getCache()));

        java.lang.String tokenCacheJson = tokenCache.getUser().getCookie();
        if (!isBlank(tokenCacheJson)) {


            //刷新token,并返回
            try {
                this.cookieToken = qrCodeHandler.refreshToken(safeObject(tokenCacheJson).get("refresh_token").getAsString());
            } catch (Throwable e) {
                SpiderDebug.log("UC refreshToken failed: " + e.getMessage());
            }

            SpiderDebug.log("UC初始化获取到的cookieToken: " + cookieToken);
        }
        SpiderDebug.log("UC初始化获取到的cookieToken: " + cookieToken);
    }

    private static class Loader {
        static volatile UCApi INSTANCE = new UCApi();
    }

    public static UCApi get() {
        return UCApi.Loader.INSTANCE;
    }

    //从配置中获取cookie
    public void setCookie(String token) throws Exception {
        if (!isBlank(token)) {
            this.cookie = token;
            initUserInfo();

        }
    }

    /**
     * 初始化UC信息
     */
    private void initUserInfo() {
        try {
            SpiderDebug.log("uc initUserInfo...");

            //extend没有cookie，从缓存中获取
            if (isBlank(cookie)) {
                SpiderDebug.log("uc cookie from ext is empty...");
                cookie = cache.getUser().getCookie();
            }
            //获取到cookie，初始化uc，并且把cookie缓存一次
            if (!isBlank(cookie) && cookie.contains("__pus")) {
                SpiderDebug.log(" initUc ...");
                initUc(this.cookie);
                cache.setUser(User.objectFrom(this.cookie));
                return;
            }

            //没有cookie，也没有serviceTicket，抛出异常，提示用户重新登录
            if (isBlank(cookie) && isBlank(serviceTicket)) {
                SpiderDebug.log("uccookie为空");
                throw new RuntimeException("uccookie为空");
            }

            String token = serviceTicket;
            HttpResult result = httpGet("https://drive.uc.cn/account/info?st=" + token + "", new HashMap<>(), getWebHeaders());
            Map json = parseSafeMap(result.getBody());
            if (json.get("success").equals(Boolean.TRUE)) {
                List<String> cookies = getHeaderIgnoreCase(result.getResp(), "set-cookie");
                List<String> cookieList = new ArrayList<>();
                for (String cookie : cookies) {
                    cookieList.add(cookie.split(";")[0]);
                }
                this.cookie += String.join(";", cookieList);

                cache.setUser(User.objectFrom(this.cookie));
                if (cache.getUser().getCookie().isEmpty()) throw new Exception(this.cookie);
                initUc(this.cookie);
            }

        } catch (Exception e) {
            // 老版这里弹输入框/二维码登录并忙等 cookie, 新版无宿主 UI 已去掉:
            // cookie 只能由配置 ext 或缓存文件 .uc 提供, 失败仅记录日志不再阻塞。
            cache.getUser().clean();
            SpiderDebug.log("uc initUserInfo failed: " + e.getMessage());
        }
    }

    public void initUc(String cookie) throws Exception {
        this.ckey = Crypto.md5(cookie);
        this.cookie = cookie;
        this.isVip = getVip();
    }


    public File getCache() {
        return new File(Path.tv(), ".uc");
    }


    public Vod getVod(ShareData shareData) throws Exception {
        getShareToken(shareData);
        List<Item> files = new ArrayList<>();
        List<Item> subs = new ArrayList<>();
        List<Map<String, Object>> listData = listFile(1, shareData, files, subs, shareData.getShareId(), shareData.getFolderId(), 1);

        List<String> playFrom = UCApi.get().getPlayFormatList();
        List<String> playFromtmp = new ArrayList<>();
        playFromtmp.add("uc原画");
      /*  for (String s : playFrom) {
            playFromtmp.add("uc" + s);
        }*/
        List<String> playUrl = new ArrayList<>();

        if (files.isEmpty()) {
            SpiderDebug.log("Files list is empty!");
            SpiderDebug.log("该分享已被取消，无法访问");
            throw new RuntimeException("该分享已被取消，无法访问");
        }
        for (int i = 0; i < files.get(files.size() - 1).getShareIndex(); i++) {
            for (int index = 0; index < playFromtmp.size(); index++) {
                List<String> vodItems = new ArrayList<>();
                for (Item video_item : files) {
                    if (video_item.getShareIndex() == i + 1) {
                        vodItems.add(video_item.getEpisodeUrl("电影"));// + findSubs(video_item.getName(), subs));
                    }
                }
                playUrl.add(String.join("#", vodItems));
            }
        }


        lastVodPlayUrl = String.join("$$$", playUrl);
        return Vod.create().id("").content("").pic("").name("")
                .playUrl(lastVodPlayUrl)
                .playFrom(String.join("$$$", playFromtmp))
                .typeName("uc云盘");
    }

    public String playerContent(String[] split, String flag) throws Exception {
        SpiderDebug.log("flag:" + flag);
        String fileId = split[0], fileToken = split[1], shareId = split[2], stoken = split[3];
        String playUrl = "";
        SpiderDebug.log("origin playUrl:" + playUrl);
        Map<String, String> header = getHeaders();
        header.remove("Host");
        header.remove("Content-Type");
        if (flag.contains("uc原画")) {
            playUrl = this.getDownload(shareId, stoken, fileId, fileToken, true);
            return Response.create().url(playUrl).string();
        } else {
            playUrl = this.getLiveTranscoding(shareId, stoken, fileId, fileToken, flag);
            return Response.create().url(proxyVideoUrl(playUrl, new HashMap<>())).string();
        }


    }

    private boolean testVideo(String url) {

        HttpResult okResult1 = httpGet(url, new HashMap<>(), Map.of("Range", "bytes=0-0"));
        return okResult1.getCode() == 206;

    }


    public Object[] proxyVideo(Map<String, String> params) throws Exception {
        String url = base64Decode(params.get("url"));
        SpiderDebug.log("proxy url :" + url);
        SpiderDebug.log("proxy header :" + base64Decode(params.get("header")));
        Map header = new Gson().fromJson(base64Decode(params.get("header")), Map.class);
        if (header == null) header = new HashMap<>();
        List<String> arr = List.of("Range", "Accept", "Accept-Encoding", "Accept-Language", "Cookie", "Origin", "Referer", "Sec-Ch-Ua", "Sec-Ch-Ua-Mobile", "Sec-Ch-Ua-Platform", "Sec-Fetch-Dest", "Sec-Fetch-Mode", "Sec-Fetch-Site", "User-Agent");
        for (String key : params.keySet()) {
            for (String s : arr) {
                if (s.toLowerCase().equals(key.toLowerCase())) {
                    header.put(key, params.get(key));
                }
            }

        }
        if (getExt(url).contains("m3u8")) {
            return getM3u8(url, header);
        }
        return proxyStream(url, header);
    }

    /**
     * 代理m3u8
     *
     * @param url
     * @param header
     * @return
     */
    private Object[] getM3u8(String url, Map header) {
        SpiderDebug.log("m3u8 url  :" + url);
        HttpResult result = httpGet(url, new HashMap<>(), header);
        String[] m3u8Arr = result.getBody().split("\n");
        List<String> listM3u8 = new ArrayList<>();

        String site = url.substring(0, url.lastIndexOf("/")) + "/";
        int mediaId = 0;
        for (String oneLine : m3u8Arr) {
            String thisOne = oneLine;

            if (oneLine.contains(".ts")) {
                mediaId++;
                thisOne = proxyVideoUrl(site + thisOne, header);
                SpiderDebug.log("m3u8 line " + mediaId + ":" + oneLine);
                SpiderDebug.log("m3u8 proxyed line " + mediaId + " :" + thisOne);

            }
            listM3u8.add(thisOne);
        }
        String m3u8Str = String.join("\n", listM3u8);
        List<String> contentTypes = getHeaderIgnoreCase(result.getResp(), "Content-Type");
        String contentType = contentTypes == null || contentTypes.isEmpty() ? "application/vnd.apple.mpegurl" : contentTypes.get(0);

        Map<String, String> respHeaders = new HashMap<>();
        //  respHeaders.put("Access-Control-Allow-Origin","*");
        //    respHeaders.put("Access-Control-Allow-Credentials","true");
        for (String key : result.getResp().keySet()) {
            respHeaders.put(key, result.getResp().get(key).get(0));
        }
        return new Object[]{result.getCode(), contentType, new ByteArrayInputStream(m3u8Str.getBytes(Charset.defaultCharset())), respHeaders};
    }

    /**
     * @param url
     * @param params get 参数
     * @param data   post json
     * @param retry
     * @param method
     * @return
     * @throws Exception
     */
    private String api(String url, Map<String, String> params, Map<String, Object> data, Integer retry, String method) throws Exception {


        int leftRetry = retry != null ? retry : 3;
        if (isBlank(cookie)) {
            if (leftRetry <= 0) return "";
            this.initUserInfo();
            if (isBlank(cookie)) return "";
            return api(url, params, data, leftRetry - 1, method);
        }
        HttpResult okResult;
        if ("GET".equals(method)) {
            okResult = httpGet(this.apiUrl + url, params, getHeaders());
        } else {
            okResult = httpPostJson(this.apiUrl + url, new Gson().toJson(data), getHeaders());
        }
        if (getHeaderIgnoreCase(okResult.getResp(), "set-cookie") != null) {
            Matcher matcher = Pattern.compile("__puus=([^;]+)").matcher(String.join(";;;", getHeaderIgnoreCase(okResult.getResp(), "set-cookie")));
            if (matcher.find()) {
                Matcher cookieMatcher = Pattern.compile("__puus=([^;]+)").matcher(this.cookie);
                if (cookieMatcher.find() && !cookieMatcher.group(1).equals(matcher.group(1))) {
                    this.cookie = this.cookie.replaceAll("__puus=[^;]+", "__puus=" + matcher.group(1));
                } else {
                    this.cookie = this.cookie + ";__puus=" + matcher.group(1);
                }
            }
        }

        if (okResult.getCode() != 200 && leftRetry > 0) {
            SpiderDebug.log("api error code:" + okResult.getCode());
            Thread.sleep(1000);
            return api(url, params, data, leftRetry - 1, method);
        }
        return okResult.getBody();
    }


    private boolean getVip() throws Exception {
        Map<String, Object> listData = parseSafeMap(api("member?pr=ucpro&fr=pc&uc_param_str=&fetch_subscribe=true&_ch=home&fetch_identity=true", null, null, 0, "GET"));
        return false;//((Map<String, String>) listData.get("data")).get("member_type").contains("VIP");
    }

    public List<String> getPlayFormatList() {
        if (this.isVip) {
            return Arrays.asList("4K", "超清", "高清", "普画");
        } else {
            return Collections.singletonList("普画");
        }
    }

    private List<String> getPlayFormatUcList() {
        if (this.isVip) {
            return Arrays.asList("4k", "2k", "super", "high", "normal", "low");
        } else {
            return Collections.singletonList("low");
        }
    }

    public ShareData getShareData(String url) {
        Pattern pattern = Pattern.compile("https://drive\\.uc\\.cn/s/([^?]+)");
        Matcher matcher = pattern.matcher(url);
        if (matcher.find()) {
            return new ShareData(matcher.group(1), "0");
        }
        return null;
    }


    private void getShareToken(ShareData shareData) throws Exception {
        if (!this.shareTokenCache.containsKey(shareData.getShareId())) {
            this.shareTokenCache.remove(shareData.getShareId());
            Map<String, Object> shareToken = parseSafeMap(api("share/sharepage/token?" + this.pr, Collections.emptyMap(), Map.of("pwd_id", shareData.getShareId(), "passcode", shareData.getSharePwd() == null ? "" : shareData.getSharePwd()), 0, "POST"));
            if (shareToken.containsKey("data") && ((Map<String, Object>) shareToken.get("data")).containsKey("stoken")) {
                this.shareTokenCache.put(shareData.getShareId(), (Map<String, Object>) shareToken.get("data"));
            }
        }
    }

    private List<Map<String, Object>> listFile(int shareIndex, ShareData shareData, List<Item> videos, List<Item> subtitles, String shareId, String folderId, Integer page) throws Exception {
        int prePage = 200;
        page = page != null ? page : 1;

        Map<String, Object> listData = parseSafeMap(api("share/sharepage/detail?" + this.pr + "&pwd_id=" + shareId + "&stoken=" + encodeURIComponent((String) this.shareTokenCache.get(shareId).get("stoken")) + "&pdir_fid=" + folderId + "&force=0&_page=" + page + "&_size=" + prePage + "&_sort=file_type:asc,file_name:asc", Collections.emptyMap(), Collections.emptyMap(), 0, "GET"));
        if (listData.get("data") == null) return Collections.emptyList();
        List<Map<String, Object>> items = (List<Map<String, Object>>) ((Map<String, Object>) listData.get("data")).get("list");
        if (items == null) return Collections.emptyList();
        List<Map<String, Object>> subDir = new ArrayList<>();
        for (Map<String, Object> item : items) {
            if (Boolean.TRUE.equals(item.get("dir"))) {
                subDir.add(item);
            } else if (Boolean.TRUE.equals(item.get("file")) && "video".equals(item.get("obj_category"))) {
                if ((Double) item.get("size") < 1024 * 1024 * 5) continue;
                item.put("stoken", this.shareTokenCache.get(shareData.getShareId()).get("stoken"));
                videos.add(Item.objectFrom(item, shareData.getShareId(), shareIndex));
            } else if ("file".equals(item.get("type")) && this.subtitleExts.contains("." + getExt((String) item.get("file_name")))) {
                subtitles.add(Item.objectFrom(item, shareData.getShareId(), shareIndex));
            }
        }
        if (page < Math.ceil((double) ((Map<String, Object>) listData.get("metadata")).get("_total") / prePage)) {
            List<Map<String, Object>> nextItems = listFile(shareIndex, shareData, videos, subtitles, shareId, folderId, page + 1);
            items.addAll(nextItems);
        }
        for (Map<String, Object> dir : subDir) {
            List<Map<String, Object>> subItems = listFile(shareIndex, shareData, videos, subtitles, shareId, dir.get("fid").toString(), null);
            items.addAll(subItems);
        }
        return items;
    }

    private Map<String, Object> findBestLCS(Item mainItem, List<Item> targetItems) {
        List<Map<String, Object>> results = new ArrayList<>();
        int bestMatchIndex = 0;
        for (int i = 0; i < targetItems.size(); i++) {
            LCSResult currentLCS = lcs(mainItem.getName(), targetItems.get(i).getName());
            Map<String, Object> result = new HashMap<>();
            result.put("target", targetItems.get(i));
            result.put("lcs", currentLCS);
            results.add(result);
            if (currentLCS.length > results.get(bestMatchIndex).get("lcs").toString().length()) {
                bestMatchIndex = i;
            }
        }
        Map<String, Object> bestMatch = results.get(bestMatchIndex);
        Map<String, Object> finalResult = new HashMap<>();
        finalResult.put("allLCS", results);
        finalResult.put("bestMatch", bestMatch);
        finalResult.put("bestMatchIndex", bestMatchIndex);
        return finalResult;
    }

    public void getFilesByShareUrl(int shareIndex, String shareInfo, List<Item> videos, List<Item> subtitles) throws Exception {
        ShareData shareData = getShareData((String) shareInfo);
        if (shareData == null) return;
        getShareToken(shareData);
        if (!this.shareTokenCache.containsKey(shareData.getShareId())) return;
        listFile(shareIndex, shareData, videos, subtitles, shareData.getShareId(), shareData.getFolderId(), 1);
        if (!subtitles.isEmpty()) {
            for (Item video : videos) {
                Map<String, Object> matchSubtitle = findBestLCS(video, subtitles);
                if (matchSubtitle.get("bestMatch") != null) {
                    video.setSubtitle((String) ((Map<String, Object>) matchSubtitle.get("bestMatch")).get("target"));
                }
            }
        }
    }

    private void clean() {
        saveFileIdCaches.clear();
    }

    private void clearSaveDir() throws Exception {

        Map<String, Object> listData = parseSafeMap(api("file/sort?" + this.pr + "&pdir_fid=" + this.saveDirId + "&_page=1&_size=200&_sort=file_type:asc,updated_at:desc", Collections.emptyMap(), Collections.emptyMap(), 0, "GET"));
        if (listData.get("data") != null && ((List<Map<String, Object>>) ((Map<String, Object>) listData.get("data")).get("list")).size() > 0) {
            List<String> list = new ArrayList<>();
            for (Map<String, Object> stringStringMap : ((List<Map<String, Object>>) ((Map<String, Object>) listData.get("data")).get("list"))) {
                list.add((String) stringStringMap.get("fid"));
            }
            api("file/delete?" + this.pr + "&uc_param_str=", Collections.emptyMap(), Map.of("action_type", 2, "filelist", list, "exclude_fids", Collections.emptyList()), 0, "POST");

        }
    }

    private void createSaveDir(boolean clean) throws Exception {
        if (this.saveDirId != null) {
            if (clean) clearSaveDir();
            return;
        }

        Map<String, Object> listData = parseSafeMap(api("file/sort?" + this.pr + "&pdir_fid=0&_page=1&_size=200&_sort=file_type:asc,updated_at:desc", Collections.emptyMap(), Collections.emptyMap(), 0, "GET"));
        if (listData.get("data") != null) {
            for (Map<String, Object> item : (List<Map<String, Object>>) ((Map<String, Object>) listData.get("data")).get("list")) {
                if (this.saveDirName.equals(item.get("file_name"))) {
                    this.saveDirId = item.get("fid").toString();
                    clearSaveDir();
                    break;
                }
            }
        }
        if (this.saveDirId == null) {
            Map<String, Object> create = parseSafeMap(api("file?" + this.pr, Collections.emptyMap(), Map.of("pdir_fid", "0", "file_name", this.saveDirName, "dir_path", "", "dir_init_lock", "false"), 0, "POST"));
            if (create.get("data") != null && ((Map<String, Object>) create.get("data")).get("fid") != null) {
                this.saveDirId = ((Map<String, Object>) create.get("data")).get("fid").toString();
            }
        }
    }

    private String save(String shareId, String stoken, String fileId, String fileToken, boolean clean) throws Exception {
        createSaveDir(clean);
        if (clean) {
            clean();
        }
        if (this.saveDirId == null) return null;
        if (stoken == null) {
            getShareToken(new ShareData(shareId, null));
            if (!this.shareTokenCache.containsKey(shareId)) return null;
        }

        Map<String, Object> saveResult = parseSafeMap(api("share/sharepage/save?" + this.pr, null, Map.of("fid_list", List.of(fileId), "fid_token_list", List.of(fileToken), "to_pdir_fid", this.saveDirId, "pwd_id", shareId, "stoken", stoken != null ? stoken : (String) this.shareTokenCache.get(shareId).get("stoken"), "pdir_fid", "0", "scene", "link"), 0, "POST"));
        if (saveResult.get("data") != null && ((Map<Object, Object>) saveResult.get("data")).get("task_id") != null) {
            int retry = 0;
            while (true) {

                Map<String, Object> taskResult = parseSafeMap(api("task?" + this.pr + "&task_id=" + ((Map<String, Object>) saveResult.get("data")).get("task_id") + "&retry_index=" + retry, Collections.emptyMap(), Collections.emptyMap(), 0, "GET"));
                if (taskResult.get("data") != null && ((Map<Object, Object>) taskResult.get("data")).get("save_as") != null && ((Map<Object, Object>) ((Map<Object, Object>) taskResult.get("data")).get("save_as")).get("save_as_top_fids") != null && ((List<String>) ((Map<String, Object>) ((Map<String, Object>) taskResult.get("data")).get("save_as")).get("save_as_top_fids")).size() > 0) {
                    return ((List<String>) ((Map<String, Object>) ((Map<Object, Object>) taskResult.get("data")).get("save_as")).get("save_as_top_fids")).get(0);
                }
                retry++;
                if (retry > 2) break;
                Thread.sleep(1000);
            }
        }
        return null;
    }

    private String getLiveTranscoding(String shareId, String stoken, String fileId, String fileToken, String flag) throws Exception {
        if (!this.saveFileIdCaches.containsKey(fileId)) {
            String saveFileId = save(shareId, stoken, fileId, fileToken, true);
            if (saveFileId == null) return null;
            this.saveFileIdCaches.put(fileId, saveFileId);
        }

        Map<String, Object> transcoding = parseSafeMap(api("file/v2/play?" + this.pr, Collections.emptyMap(), Map.of("fid", this.saveFileIdCaches.get(fileId), "resolutions", "normal,low,high,super,2k,4k", "supports", "fmp4"), 0, "POST"));
        if (transcoding.get("data") != null && ((Map<Object, Object>) transcoding.get("data")).get("video_list") != null) {
            String flagId = flag.split("-")[flag.split("-").length - 1];
            int index = findAllIndexes(getPlayFormatList(), flagId);
            String ucFormat = getPlayFormatUcList().get(index);
            for (Map<String, Object> video : (List<Map<String, Object>>) ((Map<Object, Object>) transcoding.get("data")).get("video_list")) {
                if (video.get("resolution").equals(ucFormat)) {
                    return (String) ((Map<String, Object>) video.get("video_info")).get("url");
                }
            }
            return (String) ((Map<String, Object>) ((List<Map<String, Object>>) ((Map<Object, Object>) transcoding.get("data")).get("video_list")).get(index).get("video_info")).get("url");
        }
        return null;
    }

    private String getDownload(String shareId, String stoken, String fileId, String fileToken, boolean clean) throws Exception {
        if (!this.saveFileIdCaches.containsKey(fileId)) {
            String saveFileId = save(shareId, stoken, fileId, fileToken, clean);
            if (saveFileId == null) return null;
            this.saveFileIdCaches.put(fileId, saveFileId);
        }

        //token不为空
        if (!isBlank(cookieToken)) {
            SpiderDebug.log("cookieToken不为空: " + cookieToken + ";开始下载");
            return qrCodeHandler.download(cookieToken, this.saveFileIdCaches.get(fileId));
        } else {
            Map<String, Object> down = parseSafeMap(api("file/download?" + this.pr + "&uc_param_str=", Collections.emptyMap(), Map.of("fids", List.of(this.saveFileIdCaches.get(fileId))), 0, "POST"));
            if (down.get("data") != null) {
                return ((List<Map<String, Object>>) down.get("data")).get(0).get("download_url").toString();
            }
        }


        return null;
    }

    // Helper method to convert bytes to hex string
    private String bytesToHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    // Encoding helper method
    private String encodeURIComponent(String value) {
        try {
            return java.net.URLEncoder.encode(value, "UTF-8");
        } catch (Exception e) {
            return value;
        }
    }



    // ===== 移植辅助: 老 utils.Util/Json/OkHttp/ProxyVideo 在新版无对应物, 类内复刻 =====
    private java.util.function.Function<Map<String, String>, String> proxyUrlBuilder;
    private String lastVodPlayUrl = "";

    /** 由 Spider 注入实例 proxyUrl 构建器 (Api 非 Spider 子类, 拿不到 proxyUrl)。 */
    public void setProxyUrlBuilder(java.util.function.Function<Map<String, String>, String> builder) {
        this.proxyUrlBuilder = builder;
    }

    /** 新版 Vod 无 getter, getVod 时缓存播放地址供 detailContentVodPlayUrl 取用。 */
    public String getLastVodPlayUrl() {
        return lastVodPlayUrl;
    }

    private String proxyVideoUrl(String url, Map<String, String> header) {
        if (url == null || proxyUrlBuilder == null) return url;
        Map<String, String> params = new HashMap<>();
        params.put("type", "video");
        params.put("pan", "uc"); // 供 Cloud.proxy 分发到对应 Provider
        params.put("url", base64Encode(url.getBytes(Charset.forName("UTF-8"))));
        params.put("header", base64Encode(new Gson().toJson(header == null ? new HashMap<>() : header).getBytes(Charset.forName("UTF-8"))));
        String built = proxyUrlBuilder.apply(params);
        return built == null || built.isEmpty() ? url : built;
    }

    static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> parseSafeMap(String json) {
        try {
            Map<String, Object> map = new Gson().fromJson(json, Map.class);
            return map == null ? new HashMap<>() : map;
        } catch (Throwable e) {
            SpiderDebug.log("json parse error: " + e.getMessage());
            return new HashMap<>();
        }
    }

    static com.google.gson.JsonObject safeObject(String json) {
        try {
            com.google.gson.JsonObject obj = com.google.gson.JsonParser.parseString(json).getAsJsonObject();
            return obj == null ? new com.google.gson.JsonObject() : obj;
        } catch (Throwable e) {
            return new com.google.gson.JsonObject();
        }
    }

    // 老 net.OkResult 的等价物
    static class HttpResult {
        private final int code;
        private final String body;
        private final Map<String, List<String>> resp;

        HttpResult() { this(500, "", new HashMap<>()); }

        HttpResult(int code, String body, Map<String, List<String>> resp) {
            this.code = code;
            this.body = body;
            this.resp = resp;
        }

        int getCode() { return code; }
        String getBody() { return body == null ? "" : body; }
        Map<String, List<String>> getResp() { return resp; }
    }

    private static final okhttp3.OkHttpClient HTTP = buildHttp();

    private static okhttp3.OkHttpClient buildHttp() {
        okhttp3.OkHttpClient.Builder builder = new okhttp3.OkHttpClient.Builder()
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS);
        try {
            builder.dns(com.github.catvod.crawler.Spider.safeDns());
        } catch (Throwable ignored) {
        }
        return builder.build();
    }

    private static HttpResult execute(okhttp3.Request request) {
        try (okhttp3.Response response = HTTP.newCall(request).execute()) {
            String body = response.body() == null ? "" : response.body().string();
            return new HttpResult(response.code(), body, response.headers().toMultimap());
        } catch (Throwable e) {
            SpiderDebug.log("http error: " + e.getMessage());
            return new HttpResult();
        }
    }

    private static okhttp3.Request.Builder requestBuilder(String url, Map<String, String> header) {
        okhttp3.Request.Builder builder = new okhttp3.Request.Builder().url(url);
        if (header != null) for (Map.Entry<String, String> e : header.entrySet()) {
            if (e.getKey() != null && e.getValue() != null) builder.addHeader(e.getKey(), e.getValue());
        }
        return builder;
    }

    // 老 OkHttp.get: params 原样拼到 query (不编码)
    static HttpResult httpGet(String url, Map<String, String> params, Map<String, String> header) {
        if (params != null && !params.isEmpty()) {
            StringBuilder sb = new StringBuilder(url).append("?");
            for (Map.Entry<String, String> e : params.entrySet()) sb.append(e.getKey()).append("=").append(e.getValue()).append("&");
            url = sb.substring(0, sb.length() - 1);
        }
        return execute(requestBuilder(url, header).build());
    }

    // 老 OkHttp.post(json): json 为空时退化为空表单
    static HttpResult httpPostJson(String url, String json, Map<String, String> header) {
        okhttp3.RequestBody body = (json == null || json.isEmpty())
                ? new okhttp3.FormBody.Builder().build()
                : okhttp3.RequestBody.create(json.getBytes(java.nio.charset.StandardCharsets.UTF_8), okhttp3.MediaType.get("application/json; charset=utf-8"), 0, json.getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
        return execute(requestBuilder(url, header).post(body).build());
    }

    // 老 OkHttp.post(params): 表单提交
    static HttpResult httpPostForm(String url, Map<String, String> params, Map<String, String> header) {
        okhttp3.FormBody.Builder form = new okhttp3.FormBody.Builder();
        if (params != null) for (Map.Entry<String, String> e : params.entrySet()) {
            if (e.getKey() != null && e.getValue() != null) form.add(e.getKey(), e.getValue());
        }
        return execute(requestBuilder(url, header).post(form.build()).build());
    }

    static String httpString(String url, Map<String, String> params, Map<String, String> header) {
        return url != null && url.startsWith("http") ? httpGet(url, params, header).getBody() : "";
    }

    // 老 ProxyVideo.proxy/proxyMultiThread 的等价物: 单连接流式转发 (多线程分片已去掉)
    static Object[] proxyStream(String url, Map<String, String> header) throws Exception {
        okhttp3.Response response = HTTP.newCall(requestBuilder(url, header).build()).execute();
        Map<String, String> respHeaders = new HashMap<>();
        for (String key : response.headers().names()) respHeaders.put(key, response.headers().get(key));
        String contentType = response.header("Content-Type");
        return new Object[]{response.code(), contentType,
                response.body() == null ? null : response.body().byteStream(), respHeaders};
    }

    static String getExt(String name) {
        return name.contains(".") ? name.substring(name.lastIndexOf(".") + 1) : name;
    }

    private static final List<String> MEDIA = Arrays.asList("mp4", "mkv", "wmv", "flv", "avi", "iso", "mpg", "ts", "mp3", "aac", "flac", "m4a", "ape", "ogg");

    static boolean isMedia(String text) {
        return MEDIA.contains(getExt(text).toLowerCase());
    }

    static String formatSize(double size) {
        if (size <= 0) return "";
        if (size > 1024 * 1024 * 1024 * 1024.0) {
            size /= (1024 * 1024 * 1024 * 1024.0);
            return String.format(Locale.getDefault(), "%.2f%s", size, "TB");
        } else if (size > 1024 * 1024 * 1024.0) {
            size /= (1024 * 1024 * 1024.0);
            return String.format(Locale.getDefault(), "%.2f%s", size, "GB");
        } else if (size > 1024 * 1024.0) {
            size /= (1024 * 1024.0);
            return String.format(Locale.getDefault(), "%.2f%s", size, "MB");
        } else {
            size /= 1024.0;
            return String.format(Locale.getDefault(), "%.2f%s", size, "KB");
        }
    }

    static class LCSResult {
        public int length;
        public String sequence;
        public int offset;

        LCSResult(int length, String sequence, int offset) {
            this.length = length;
            this.sequence = sequence;
            this.offset = offset;
        }
    }

    static LCSResult lcs(String str1, String str2) {
        if (str1 == null || str2 == null) return new LCSResult(0, "", 0);
        StringBuilder sequence = new StringBuilder();
        int str1Length = str1.length();
        int str2Length = str2.length();
        int[][] num = new int[str1Length][str2Length];
        int maxlen = 0;
        int lastSubsBegin = 0;
        for (int i = 0; i < str1Length; i++) {
            for (int j = 0; j < str2Length; j++) {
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
                            lastSubsBegin = thisSubsBegin;
                            sequence.setLength(0);
                            sequence.append(str1.substring(lastSubsBegin, i + 1));
                        }
                    }
                }
            }
        }
        return new LCSResult(maxlen, sequence.toString(), lastSubsBegin);
    }

    static Integer findAllIndexes(List<String> arr, String value) {
        for (int i = 0; i < arr.size(); i++) {
            if (arr.get(i).equals(value)) return i;
        }
        return 0;
    }

    // 老 Util.encodeParam/decodeParamCompat: JSON 数组 -> UTF-8 -> URL-safe Base64 无填充
    static String encodeParam(String... values) {
        com.google.gson.JsonArray array = new com.google.gson.JsonArray();
        if (values != null) for (String value : values) array.add(value == null ? "" : value);
        return java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString(array.toString().getBytes(Charset.forName("UTF-8")));
    }

    public static String[] decodeParamCompat(String data, int size) {
        if (data == null || data.isEmpty()) return null;
        try {
            byte[] bytes = java.util.Base64.getUrlDecoder().decode(data);
            com.google.gson.JsonElement element = com.google.gson.JsonParser.parseString(new String(bytes, Charset.forName("UTF-8")));
            if (element != null && element.isJsonArray() && element.getAsJsonArray().size() == size) {
                String[] values = new String[size];
                for (int i = 0; i < size; i++) values[i] = element.getAsJsonArray().get(i).getAsString();
                return values;
            }
        } catch (Throwable ignored) {
        }
        String[] legacy = data.split("\\+\\+", -1);
        return legacy.length == size ? legacy : null;
    }

    static String base64Encode(byte[] bytes) {
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static String base64Decode(String s) {
        if (s == null) return "";
        try {
            return new String(java.util.Base64.getUrlDecoder().decode(s), Charset.forName("UTF-8"));
        } catch (Throwable e) {
            return new String(java.util.Base64.getMimeDecoder().decode(s), Charset.forName("UTF-8"));
        }
    }

    static String sha256Hex(String input) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(Charset.defaultCharset()));
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) {
                String hex = Integer.toHexString(0xff & b);
                if (hex.length() == 1) sb.append('0');
                sb.append(hex);
            }
            return sb.toString();
        } catch (Throwable e) {
            throw new RuntimeException(e);
        }
    }

    private static List<String> getHeaderIgnoreCase(Map<String, List<String>> resp, String name) {
        if (resp == null) return null;
        for (Map.Entry<String, List<String>> entry : resp.entrySet()) {
            if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(name)) return entry.getValue();
        }
        return null;
    }

    // ===== 老 api/UCTokenHandler 内联 (扫码 UI/轮询已去掉, 保留 refreshToken/download) =====
    static class TokenHandler {
        private static final String CLIENT_ID = "5acf882d27b74502b7040b0c65519aa7";
        private static final String SIGN_KEY = "l3srvtd7p42l0d0x1u8d7yc8ye9kki4d";
        private static final String API_URL = "https://open-api-drive.uc.cn";
        private static final String CODE_API_URL = "http://api.extscreen.com/ucdrive";


        private Map<String, String> addition = new HashMap<>();
        private Map<String, String> conf = new HashMap<>();


        private final Cache cache;

        public File getCache() {
            return new File(Path.tv(), ".uctoken");
        }

        TokenHandler() {
            addition.put("DeviceID", "07b48aaba8a739356ab8107b5e230ad4");
            conf.put("api", API_URL);
            conf.put("clientID", CLIENT_ID);
            conf.put("signKey", SIGN_KEY);
            conf.put("appVer", "1.6.8");
            conf.put("channel", "UCTVOFFICIALWEB");
            conf.put("codeApi", CODE_API_URL);
            cache = Cache.objectFrom(Path.read(getCache()));
        }

        private String generateUUID() {
            return UUID.randomUUID().toString();
        }

        private String generateDeviceID(String timestamp) {

            return Crypto.md5(timestamp).substring(0, 16);
        }

        private String generateReqId(String deviceID, String timestamp) {

            return Crypto.md5(deviceID + timestamp).substring(0, 16);
        }

        private String generateXPanToken(String method, String pathname, String timestamp, String key) {

            return sha256Hex(method + "&" + pathname + "&" + timestamp + "&" + key);
        }

        /**
         * 获取访问令牌或者刷新令牌
         *
         * @param code
         * @param refresh 是否刷新，如果是，code为refresh_token
         * @return
         * @throws UnsupportedEncodingException
         */
        public HttpResult getAccessToken(String code, boolean refresh) {

            String timestamp = String.valueOf(new Date().getTime() / 1000 + 1) + "000";
            String deviceID = isBlank((String) addition.get("DeviceID")) ? (String) addition.get("DeviceID") : generateDeviceID(timestamp);
            Map<String, String> headers = new HashMap<>();
            headers.put("Accept", "application/json, text/plain, */*");
            headers.put("User-Agent", "Mozilla/5.0 (Linux; U; Android 13; zh-cn; M2004J7AC Build/UKQ1.231108.001) AppleWebKit/533.1 (KHTML, like Gecko) Mobile Safari/533.1");

            String pathname = "/token";
            String reqId = generateReqId(deviceID, timestamp);

            Map<String, String> postData = new HashMap<>();
            postData.put("req_id", reqId);
            postData.put("app_ver", (String) conf.get("appVer"));
            postData.put("device_id", deviceID);
            postData.put("device_brand", "Xiaomi");
            postData.put("platform", "tv");
            postData.put("device_name", "M2004J7AC");
            postData.put("device_model", "M2004J7AC");
            postData.put("build_device", "M2004J7AC");
            postData.put("build_product", "M2004J7AC");
            postData.put("device_gpu", "Adreno (TM) 550");
            try {
                postData.put("activity_rect", URLEncoder.encode("{}", "UTF-8"));
            } catch (Exception e) {

                SpiderDebug.log("encode出错" + e.getMessage());
                return null;
            }

            postData.put("channel", conf.get("channel"));
            if (refresh) {
                postData.put("refresh_token", code);
                SpiderDebug.log("开始刷新uc accesstoken");
            } else {
                postData.put("code", code);
                SpiderDebug.log("开始获取uc accesstoken");
            }


            return httpPostJson(conf.get("codeApi") + pathname, new Gson().toJson(postData), headers);
        }
        /**
         * 刷新refresh token
         *
         * @param refreshToken 刷新token
         * @return  防火新的accesstoken
         */
        public String refreshToken(String refreshToken) {
            HttpResult okResult1 = this.getAccessToken(refreshToken, true);

            if (okResult1.getCode() == 200) {
                JsonObject tokenResData = safeObject(okResult1.getBody());
                SpiderDebug.log("uc Token刷新成功：" + tokenResData.get("data").getAsJsonObject().get("access_token").getAsString());
                //保存到本地
                cache.setTokenUser(User.objectFrom(new Gson().toJson(tokenResData.get("data").getAsJsonObject())));
                return tokenResData.get("data").getAsJsonObject().get("access_token").getAsString();
            }
            return "";
        }

        public String download(String token, String saveFileId) throws Exception {
            SpiderDebug.log("开始下载:" + saveFileId + ";token:" + token);
            String pathname = "/file";
            String timestamp = String.valueOf(new Date().getTime() / 1000 + 1) + "000";
            String deviceID = isBlank((String) addition.get("DeviceID")) ? (String) addition.get("DeviceID") : generateDeviceID(timestamp);
            String reqId = generateReqId(deviceID, timestamp);
            String xPanToken = generateXPanToken("GET", pathname, timestamp, (String) conf.get("signKey"));

            Map<String, String> headers = new HashMap<>();
            //headers.put("Accept-Encoding", "gzip");
            headers.put("content-type", "text/plain;charset=UTF-8");
            headers.put("User-Agent", "Mozilla/5.0 (Linux; U; Android 13; zh-cn; M2004J7AC Build/UKQ1.231108.001) AppleWebKit/533.1 (KHTML, like Gecko) Mobile Safari/533.1");
            headers.put("x-pan-tm", timestamp);
            headers.put("x-pan-token", xPanToken);
            headers.put("x-pan-client-id", (String) conf.get("clientID"));


            Map<String, String> params = new HashMap<>();
            params.put("req_id", reqId);
            params.put("access_token", token);
            params.put("app_ver", (String) conf.get("appVer"));
            params.put("device_id", deviceID);
            params.put("device_brand", "Xiaomi");
            params.put("platform", "tv");
            params.put("device_name", "M2004J7AC");
            params.put("device_model", "M2004J7AC");
            params.put("build_device", "M2004J7AC");
            params.put("build_product", "M2004J7AC");
            params.put("device_gpu", "Adreno (TM) 550");
            params.put("activity_rect", URLEncoder.encode("{}", "UTF-8"));
            params.put("channel", (String) conf.get("channel"));
            params.put("method", "streaming");
            params.put("group_by", "source");
            params.put("fid", saveFileId);
            params.put("resolution", "low,normal,high,super,2k,4k");
            params.put("support", "dolby_vision");

            HttpResult okResult1 = httpGet(API_URL + pathname, params, headers);
            JsonObject obj = safeObject(okResult1.getBody());
            if (okResult1.getCode() != 200) {
                SpiderDebug.log(obj.get("error_info").getAsString());
                SpiderDebug.log("uc TV 错误信息：" + obj.get("error_info").getAsString());
                return null;
            }
            String downloadUrl = obj.get("data").getAsJsonObject().get("video_info").getAsJsonArray().get(0).getAsJsonObject().get("url").getAsString();
            SpiderDebug.log("uc TV 下载文件内容：" + downloadUrl);
            return downloadUrl;
        }

    }

    // ===== 老 bean/uc/* 内联 (新仓库打包只带 spider 包, bean 子包不进 jar) =====
    public static class ShareData {
        private String shareId;
        private String folderId;
        private String sharePwd;

        public ShareData(String shareId, String folderId) {
            this.shareId = shareId;
            this.folderId = folderId;
        }

        public String getSharePwd() { return sharePwd; }
        public void setSharePwd(String sharePwd) { this.sharePwd = sharePwd; }
        public String getShareId() { return shareId; }
        public void setShareId(String shareId) { this.shareId = shareId; }
        public String getFolderId() { return folderId; }
        public void setFolderId(String folderId) { this.folderId = folderId; }
    }

    static class Item {
        private String fileId = "";
        private String shareId = "";
        private String shareToken = "";
        private String shareFileToken = "";
        private String seriesId = "";
        private String name = "";
        private String type = "";
        private String formatType = "";
        private Double size = 0d;
        private String parent = "";
        private String shareData = null;
        private int shareIndex = 0;
        private Double lastUpdateAt = 0d;
        private String subtitle;

        static Item objectFrom(Map<String, Object> itemJson, String shareId, int shareIndex) {
            Item item = new Item();
            item.fileId = itemJson.get("fid") != null ? (String) itemJson.get("fid") : "";
            item.shareId = shareId;
            item.shareToken = itemJson.get("stoken") != null ? (String) itemJson.get("stoken") : "";
            item.shareFileToken = itemJson.get("share_fid_token") != null ? (String) itemJson.get("share_fid_token") : "";
            item.seriesId = itemJson.get("series_id") != null ? (String) itemJson.get("series_id") : "";
            item.name = itemJson.get("file_name") != null ? (String) itemJson.get("file_name") : "";
            item.type = itemJson.get("obj_category") != null ? (String) itemJson.get("obj_category") : "";
            item.formatType = itemJson.get("format_type") != null ? (String) itemJson.get("format_type") : "";
            item.size = itemJson.get("size") != null ? (Double) itemJson.get("size") : 0d;
            item.parent = itemJson.get("pdir_fid") != null ? (String) itemJson.get("pdir_fid") : "";
            item.lastUpdateAt = itemJson.get("last_update_at") != null ? (Double) itemJson.get("last_update_at") : 0d;
            item.shareIndex = shareIndex;
            return item;
        }

        String getFileExtension() {
            String[] arr = name.split("\\.");
            return arr[arr.length - 1];
        }

        String getSubtitle() { return subtitle; }
        void setSubtitle(String subtitle) { this.subtitle = subtitle; }
        String getFileId() { return fileId.isEmpty() ? "" : fileId; }
        String getName() { return name.isEmpty() ? "" : name; }
        int getShareIndex() { return shareIndex; }

        String getDisplayName(String typeName) {
            String display = getName();
            if (typeName.equals("电视剧")) {
                String[] replaceNameList = {"4k", "4K"};
                display = display.replaceAll("\\." + getFileExtension(), "");
                for (String replaceName : replaceNameList) display = display.replaceAll(replaceName, "");
                display = Pattern.compile("/\\.S01E(.*?)\\./").matcher(display).find() ? display.split("/\\.S01E(.*?)\\./")[1] : display;
                String[] numbers = display.split("\\d+");
                if (numbers.length > 0) display = numbers[0];
            }
            return display + " " + formatSize(size);
        }

        String getEpisodeUrl(String typeName) {
            return getDisplayName(typeName) + "$" + encodeParam(getFileId(), shareFileToken, shareId, shareToken);
        }
    }

    static class User {
        @com.google.gson.annotations.SerializedName("cookie")
        private String cookie;

        User(String cookie) { this.cookie = cookie; }

        String getCookie() { return cookie == null ? "" : cookie; }
        void setCookie(String cookie) { this.cookie = cookie; }
        static User objectFrom(String cookie) { return new User(cookie); }
        void clean() { this.cookie = ""; }
    }

    static class Cache {
        @com.google.gson.annotations.SerializedName("user")
        private User user;

        static Cache objectFrom(String str) {
            try {
                Cache item = new Gson().fromJson(str, Cache.class);
                return item == null ? new Cache() : item;
            } catch (Throwable e) {
                return new Cache();
            }
        }

        User getUser() { return user == null ? new User("") : user; }

        void setUser(User user) {
            this.user = user;
            this.save();
        }

        public void setTokenUser(User user) {
            this.user = user;
            this.saveToken();
        }

        public void saveToken() {
            String data = toString();
            new Thread(() -> Path.write(new File(Path.tv(), ".uctoken"), data.getBytes(Charset.forName("UTF-8")))).start();
        }

        void save() {
            String data = toString();
            new Thread(() -> Path.write(new File(Path.tv(), ".uc"), data.getBytes(Charset.forName("UTF-8")))).start();
        }

        @Override
        public String toString() {
            return new Gson().toJson(this);
        }
    }
}
