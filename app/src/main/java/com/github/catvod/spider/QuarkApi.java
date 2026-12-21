package com.github.catvod.spider;

import com.github.catvod.bean.Vod;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.utils.Crypto;
import com.github.catvod.utils.Path;
import com.github.catvod.utils.Response;
import com.google.gson.Gson;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 夸克网盘 Api, 由老版 com.github.catvod.api.QuarkApi + bean/quark/* 移植:
 * 包名改到 spider (打包只带 spider 包), bean 内联为静态内部类;
 * OkHttp/OkResult -> 类内 okhttp3 直连, Result -> Response, Util.MD5 -> Crypto.md5;
 * 扫码/弹窗登录 (Init/QRCode/AlertDialog) 新版无宿主 UI 已去掉, cookie 靠 ext 或 .quark 缓存;
 * 播放代理改实例 proxy(Map)+proxyUrl (builder 由 Quark 注入), 多线程分片代理降为单连接流式转发。
 */
public class QuarkApi {
    private String apiUrl = "https://drive-pc.quark.cn/1/clouddrive/";
    private String cookie = "";
    private String ckey = "";
    private Map<String, Map<String, Object>> shareTokenCache = new HashMap<>();
    private String pr = "pr=ucpro&fr=pc";
    private List<String> subtitleExts = Arrays.asList(".srt", ".ass", ".scc", ".stl", ".ttml");
    private Map<String, String> saveFileIdCaches = new HashMap<>();
    private String saveDirId = null;
    private String saveDirName = "TV";
    private boolean isVip = false;
    private final Cache cache;

    /**
     * 解析单个cookie项，格式为 name=value
     */
    private static final Pattern COOKIE_ITEM = Pattern.compile("^\\s*([^=;\\s]+)\\s*=\\s*([^;]*)");

    /**
     * 大小写不敏感地获取响应头
     */
    private static List<String> getHeaderIgnoreCase(Map<String, List<String>> resp, String name) {
        if (resp == null) return null;
        for (Map.Entry<String, List<String>> entry : resp.entrySet()) {
            if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(name)) return entry.getValue();
        }
        return null;
    }

    /**
     * 解析cookie字符串为有序map，同名项以后出现的值覆盖前面的，天然去掉重复项
     */
    private static Map<String, String> parseCookies(String cookie) {
        Map<String, String> map = new LinkedHashMap<>();
        if (isBlank(cookie)) return map;
        for (String item : cookie.split(";")) {
            String one = item.trim();
            if (one.isEmpty()) continue;
            int idx = one.indexOf('=');
            if (idx <= 0) continue;
            String name = one.substring(0, idx).trim();
            if (name.isEmpty()) continue;
            map.put(name, one.substring(idx + 1).trim());
        }
        return map;
    }

    /**
     * 把cookie map还原成请求头用的字符串
     */
    private static String buildCookies(Map<String, String> map) {
        List<String> list = new ArrayList<>();
        for (Map.Entry<String, String> entry : map.entrySet()) {
            list.add(entry.getKey() + "=" + entry.getValue());
        }
        return String.join(";", list);
    }

    /**
     * 更新cookie中某个name的值，已存在则覆盖，不存在则追加
     */
    private void updateCookie(String name, String value) {
        Map<String, String> map = parseCookies(this.cookie);
        map.put(name, value);
        this.cookie = buildCookies(map);
    }

    /**
     * 合并响应中的Set-Cookie，同名覆盖，不会重复追加
     */
    private void mergeSetCookies(List<String> setCookies) {
        if (setCookies == null || setCookies.isEmpty()) return;
        Map<String, String> map = parseCookies(this.cookie);
        for (String setCookie : setCookies) {
            if (isBlank(setCookie)) continue;
            //只取第一个 name=value，忽略 Path/Expires 等属性
            int idx = setCookie.indexOf(';');
            String item = (idx >= 0 ? setCookie.substring(0, idx) : setCookie).trim();
            Matcher matcher = COOKIE_ITEM.matcher(item);
            if (!matcher.find()) continue;
            String value = matcher.group(2).trim();
            //空值通常是服务端用来删除cookie的，忽略即可，避免误清空已有值
            if (value.isEmpty()) continue;
            map.put(matcher.group(1), value);
        }
        this.cookie = buildCookies(map);
    }


    private String serviceTicket;

    public Object[] proxyVideo(Map<String, String> params, String url, Map<String, String> header) throws Exception {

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

        HttpResult result = httpGet(url, new HashMap<>(), header);
        String[] m3u8Arr = result.getBody().split("\n");
        List<String> listM3u8 = new ArrayList<>();

        String site = url.substring(0, url.lastIndexOf("/")) + "/";
        int mediaId = 0;
        for (String oneLine : m3u8Arr) {
            String thisOne = oneLine;
            if (oneLine.contains(".ts")) {
                thisOne = proxyVideoUrl(site + thisOne, header);
                mediaId++;
            }
            listM3u8.add(thisOne);
        }
        String m3u8Str = String.join("\n", listM3u8);
        List<String> contentTypes = getHeaderIgnoreCase(result.getResp(), "Content-Type");
        String contentType = contentTypes == null || contentTypes.isEmpty() ? "application/vnd.apple.mpegurl" : contentTypes.get(0);

        Map<String, String> respHeaders = new HashMap<>();
        for (String key : result.getResp().keySet()) {
            respHeaders.put(key, result.getResp().get(key).get(0));
        }
        return new Object[]{result.getCode(), contentType, new ByteArrayInputStream(m3u8Str.getBytes(Charset.forName("UTF-8"))), respHeaders};
    }

    private static class Loader {
        static volatile QuarkApi INSTANCE = new QuarkApi();
    }

    public static QuarkApi get() {
        return QuarkApi.Loader.INSTANCE;
    }

    public void setCookie(String token) throws Exception {
        if (!isBlank(token)) {
            //配置里的cookie可能已经包含重复项，这里统一去重
            this.cookie = buildCookies(parseCookies(token));
            initUserInfo();
        }
    }

    private Map<String, String> getHeaders() {
        Map<String, String> headers = new HashMap<>();
        headers.put("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) quark-cloud-drive/2.5.20 Chrome/100.0.4896.160 Electron/18.3.5.4-b478491100 Safari/537.36 Channel/pckk_other_ch");
        headers.put("Referer", "https://pan.quark.cn/");
        headers.put("Content-Type", "application/json");
        headers.put("Cookie", cookie);
        headers.put("Host", "drive-pc.quark.cn");
        return headers;
    }

    private Map<String, String> getWebHeaders() {
        Map<String, String> headers = new HashMap<>();
        headers.put("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) quark-cloud-drive/2.5.20 Chrome/100.0.4896.160 Electron/18.3.5.4-b478491100 Safari/537.36 Channel/pckk_other_ch");
        headers.put("Referer", "https://pan.quark.cn/");
        headers.put("Cookie", cookie);
        return headers;
    }

    public void initQuark(String cookie) throws Exception {
        //统一去重，防止cookie中出现同名重复项
        this.cookie = buildCookies(parseCookies(cookie));
        this.ckey = Crypto.md5(this.cookie);
        this.isVip = getVip();
    }

    private QuarkApi() {
        cache = Cache.objectFrom(Path.read(getCache()));
    }

    public File getCache() {
        return new File(Path.tv(), ".quark");
    }

    public Vod getVod(ShareData shareData) throws Exception {
        getShareToken(shareData);
        List<Item> files = new ArrayList<>();
        List<Item> subs = new ArrayList<>();
        try {
            List<Map<String, Object>> listData = listFile(1, shareData, files, subs, shareData.getShareId(), shareData.getFolderId(), 1);

        } catch (Exception e) {
            SpiderDebug.log("资源已取消:" + e.getMessage());
            SpiderDebug.log("资源已取消");
            throw new RuntimeException(e);
        }

        List<String> playFrom = QuarkApi.get().getPlayFormatList();

        List<String> playFromtmp = new ArrayList<>();
        playFromtmp.add("quark原画");
        for (String s : playFrom) {
            playFromtmp.add("quark" + s);
        }

        List<String> playUrl = new ArrayList<>();

        if (files.isEmpty()) {
            return null;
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
                .typeName("夸克云盘");
    }

    public String playerContent(String[] split, String flag) throws Exception {

        String fileId = split[0], fileToken = split[1], shareId = split[2], stoken = split[3];
        String playUrl = "";
        Map<String, String> header = getHeaders();
        header.remove("Host");
        header.remove("Content-Type");
        if (flag.contains("quark原画")) {
            playUrl = this.getDownload(shareId, stoken, fileId, fileToken, true);
            return Response.create().url(proxyVideoUrl(playUrl, header)).format("application/octet-stream").header(header).string();
        } else {
            playUrl = this.getLiveTranscoding(shareId, stoken, fileId, fileToken, flag);
            return Response.create().url(proxyVideoUrl(playUrl, header)).format("application/octet-stream").header(header).string();
        }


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
        List<String> setCookies = getHeaderIgnoreCase(okResult.getResp(), "set-cookie");
        if (setCookies != null && !setCookies.isEmpty()) {
            Matcher matcher = Pattern.compile("__puus=([^;]+)").matcher(String.join(";;;", setCookies));
            if (matcher.find()) {
                //同名cookie只保留最新的一个，避免重复追加导致cookie串越拼越长
                updateCookie("__puus", matcher.group(1));
            }
        }

        if (okResult.getCode() != 200 && leftRetry > 0) {
            SpiderDebug.log("api error code:" + okResult.getCode());
            Thread.sleep(1000);
            return api(url, params, data, leftRetry - 1, method);
        }
        return okResult.getBody();
    }

    public void initUserInfo() {
        try {
            SpiderDebug.log("initUserInfo...");

            //extend没有cookie，从缓存中获取
            if (isBlank(cookie)) {
                SpiderDebug.log(" cookie from ext is empty...");
                cookie = cache.getUser().getCookie();
            }
            //获取到cookie，初始化quark，并且把cookie缓存一次
            if (!isBlank(cookie) && cookie.contains("__pus")) {
                SpiderDebug.log(" initQuark ...");
                initQuark(this.cookie);
                cache.setUser(User.objectFrom(this.cookie));
                return;
            }

            //没有cookie，也没有serviceTicket，抛出异常，提示用户重新登录
            if (isBlank(cookie) && isBlank(serviceTicket)) {
                SpiderDebug.log("cookie为空");
                throw new RuntimeException("cookie为空");
            }

            String token = serviceTicket;
            HttpResult result = httpGet("https://pan.quark.cn/account/info?st=" + token + "&lw=scan", new HashMap<>(), getWebHeaders());
            Map json = parseSafeMap(result.getBody());
            if (json.get("success").equals(Boolean.TRUE)) {
                List<String> cookies = getHeaderIgnoreCase(result.getResp(), "set-cookie");
                //合并而不是追加，避免cookie中出现重复项
                mergeSetCookies(cookies);

                cache.setUser(User.objectFrom(this.cookie));
                if (cache.getUser().getCookie().isEmpty()) throw new Exception(this.cookie);
                initQuark(this.cookie);
            }

        } catch (Exception e) {
            // 老版这里弹输入框/二维码登录并忙等 cookie, 新版无宿主 UI 已去掉:
            // cookie 只能由配置 ext 或缓存文件 .quark 提供, 失败仅记录日志不再阻塞。
            cache.getUser().clean();
            SpiderDebug.log("quark initUserInfo failed: " + e.getMessage());
        }
    }

    public ShareData getShareData(String url) {
        Pattern pattern = Pattern.compile("https://pan\\.quark\\.cn/s/([^\\\\|#/]+)");
        Matcher matcher = pattern.matcher(url);
        if (matcher.find()) {
            return new ShareData(matcher.group(1), "0");
        }
        return null;
    }

    private boolean getVip() throws Exception {
        Map<String, Object> listData = parseSafeMap(api("member?pr=ucpro&fr=pc&uc_param_str=&fetch_subscribe=true&_ch=home&fetch_identity=true", null, null, 0, "GET"));
        return ((Map<String, String>) listData.get("data")).get("member_type").contains("VIP");
    }

    public List<String> getPlayFormatList() {
        if (this.isVip) {
            return Arrays.asList("4K"/*, "超清", "高清", "普画"*/);
        } else {
            return Collections.singletonList("普画");
        }
    }

    private List<String> getPlayFormatQuarkList() {
        if (this.isVip) {
            return Arrays.asList("4k", "2k", "super", "high", "normal", "low");
        } else {
            return Collections.singletonList("low");
        }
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
            } else if (Boolean.TRUE.equals(item.get("file")) && (isMedia((String) item.get("file_name")))) {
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

        if (listData.get("data") != null) {
            List<Map<String, Object>> fileList = (List<Map<String, Object>>) ((Map<String, Object>) listData.get("data")).get("list");
            if (fileList.size() >= 10) {
                List<String> fileIdsToDelete = new ArrayList<>();
                for (Map<String, Object> file : fileList) {
                    fileIdsToDelete.add((String) file.get("fid"));
                }
                api("file/delete?" + this.pr + "&uc_param_str=", Collections.emptyMap(), Map.of("action_type", 2, "filelist", fileIdsToDelete, "exclude_fids", Collections.emptyList()), 0, "POST");
            }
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
            String quarkFormat = getPlayFormatQuarkList().get(index);
            for (Map<String, Object> video : (List<Map<String, Object>>) ((Map<Object, Object>) transcoding.get("data")).get("video_list")) {
                if (video.get("resolution").equals(quarkFormat)) {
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
        Map<String, Object> down = parseSafeMap(api("file/download?" + this.pr + "&uc_param_str=", Collections.emptyMap(), Map.of("fids", List.of(this.saveFileIdCaches.get(fileId))), 0, "POST"));
        if (down.get("data") != null) {
            return ((List<Map<String, Object>>) down.get("data")).get(0).get("download_url").toString();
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
        params.put("pan", "quark"); // 供 Cloud.proxy 分发到对应 Provider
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

    // ===== 老 bean/quark/* 内联 (新仓库打包只带 spider 包, bean 子包不进 jar) =====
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

        void save() {
            String data = toString();
            new Thread(() -> Path.write(new File(Path.tv(), ".quark"), data.getBytes(Charset.forName("UTF-8")))).start();
        }

        @Override
        public String toString() {
            return new Gson().toJson(this);
        }
    }
}
