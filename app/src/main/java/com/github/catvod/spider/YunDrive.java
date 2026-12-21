package com.github.catvod.spider;


import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.crawler.Spider;
import com.github.catvod.utils.Json;
import com.github.catvod.utils.Path;
import com.github.catvod.utils.Response;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;


import java.io.IOException;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 移植说明: 老版 api.YunDrive 迁入 spider 包; bean.yun 与 YunTokenHandler 内联;
 * net.OkHttp 改 okhttp3 类内 Http; commons-codec Base64 改 java.util.Base64;
 * Result 改 Response; Launcher 代理改 YiDongYun 实例 proxy+proxyUrl。
 */
public class YunDrive {
    private final Pattern regex = Pattern.compile("https://yun\\.139\\.com/shareweb/#/w/i/([^&]+)");
    private final SecretKeySpec secretKey;
    private final String baseUrl = "https://share-kd-njs.yun.139.com/yun-share/richlifeApp/devapp/IOutLink/";
    private final Map<String, String> baseHeaders = new HashMap<>();

    private final Map<String, JsonObject> cache = new HashMap<>();

    private static class Loader {
        static volatile YunDrive INSTANCE = new YunDrive();
    }

    public static YunDrive get() {
        return Loader.INSTANCE;
    }

    public YunDrive() {

        this.secretKey = new SecretKeySpec("PVGDwmcvfs1uV3d1".getBytes(StandardCharsets.UTF_8), "AES");
        baseHeaders.put("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36");
        baseHeaders.put("Content-Type", "application/json");
        baseHeaders.put("hcy-cool-flag", "1");
        baseHeaders.put("x-deviceinfo", "||3|12.27.0|chrome|131.0.0.0|5c7c68368f048245e1ce47f1c0f8f2d0||windows 10|1536X695|zh-CN|||");

    }

    private String encrypt(String data) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS7Padding");
        byte[] ivBytes = new byte[16];
        new SecureRandom().nextBytes(ivBytes);
        cipher.init(Cipher.ENCRYPT_MODE, secretKey, new IvParameterSpec(ivBytes));
        byte[] encrypted = cipher.doFinal(data.getBytes(StandardCharsets.UTF_8));
        byte[] combined = new byte[ivBytes.length + encrypted.length];
        System.arraycopy(ivBytes, 0, combined, 0, ivBytes.length);
        System.arraycopy(encrypted, 0, combined, ivBytes.length, encrypted.length);
        return java.util.Base64.getEncoder().encodeToString(combined);

    }

    private String decrypt(String data) throws GeneralSecurityException {
        byte[] combined = java.util.Base64.getMimeDecoder().decode(data);
        byte[] ivBytes = Arrays.copyOfRange(combined, 0, 16);
        byte[] encrypted = Arrays.copyOfRange(combined, 16, combined.length);
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS7Padding");
        cipher.init(Cipher.DECRYPT_MODE, secretKey, new IvParameterSpec(ivBytes));
        return new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
    }

    public String extractLinkID(String url) {
        String linkID = "";
        Matcher matcher = regex.matcher(url);
        boolean finded = matcher.find();
        if (!finded) {
            matcher = Pattern.compile("https://caiyun\\.139\\.com/m/i\\?([^&]+)").matcher(url);
            finded = matcher.find();
        }
        if (!finded) {
            matcher = Pattern.compile("https://yun.139.com/shareweb/#/w/i/([\\w-]+)").matcher(url);
            finded = matcher.find();
        }
        if (!finded) {
            matcher = Pattern.compile("https://caiyun.139.com/w/i/([\\w-]+)").matcher(url);
            finded = matcher.find();
        }

        if (finded) linkID = matcher.group(1);
        return linkID;
    }

    public JsonObject fetchShareInfo(String pCaID, String linkID) throws IOException, GeneralSecurityException {
        if (linkID.isEmpty()) throw new IllegalStateException("linkID not initialized");

        String cacheKey = linkID + "-" + pCaID;
        if (cache.containsKey(cacheKey)) return cache.get(cacheKey);

        Map<String, Object> requestBody = Map.of("getOutLinkInfoReq", Map.of("account", "", "linkID", linkID, "passwd", "", "caSrt", 1, "coSrt", 1, "srtDr", 0, "bNum", 1, "pCaID", pCaID, "eNum", 200), "commonAccountInfo", Map.of("account", "", "accountType", 1));


        Http.Res okResult = Http.postJson(baseUrl + "getOutLinkInfoV6", encrypt(new com.google.gson.Gson().toJson(requestBody)), baseHeaders);
        if(!safeObject(decrypt(okResult.body)).has("data") || safeObject(decrypt(okResult.body)).get("data").isJsonNull()){
            SpiderDebug.log("该分享已被取消，无法访问");
            throw new RuntimeException("该分享已被取消，无法访问");
        }
        JsonObject result = safeObject(decrypt(okResult.body)).getAsJsonObject("data");
        cache.put(cacheKey, result);
        return result;
    }

    public Map<String, List<Map<String, String>>> processShareData(String url) throws Exception {
        if (url == null || url.isEmpty()) return Collections.emptyMap();

        boolean isUrl = url.startsWith("http");
        String pCaID = isUrl ? "root" : url;
        String linkID = "";
        if (isUrl) linkID = extractLinkID(url);

        List<Map<String, String>> fileList = fetchFileList(pCaID, linkID);
        Map<String, List<Map<String, String>>> result = new LinkedHashMap<>();

        for (Map<String, String> item : fileList) {
            String name = item.get("name");
            List<Map<String, String>> subItems = fetchUrlList(item.get("path"), linkID);
            if (!subItems.isEmpty()) {

                List<Map<String, String>> list = result.get(name);
                if (list == null) {
                    list = new ArrayList<>();
                    result.put(name, list);
                }
                list.addAll(subItems);

            }
        }

        if (result.isEmpty()) {
            List<Map<String, String>> rootItems = fetchFileList(url, linkID);
            List<Map<String, String>> filteredList = new ArrayList<>();
            for (Map<String, String> m : rootItems) {
                if (!m.isEmpty()) {
                    filteredList.add(m);
                }
            }
            result.put("root", filteredList);
        }
        return result;
    }

    private List<Map<String, String>> fetchFileList(String pCaID, String linkID) throws Exception {
        if (pCaID == null) return Collections.emptyList();

        String actualID = pCaID.startsWith("http") ? "root" : pCaID;
        JsonObject response = fetchShareInfo(actualID, linkID);
        if (!response.has("caLst")) return Collections.emptyList();

        List<Map<String, String>> items = new ArrayList<>();
        Pattern filter = Pattern.compile("App|活动中心|免费|1T空间|免流");
        JsonElement array = response.get("caLst");
        if (!array.isJsonNull()) {
            for (JsonElement element : array.getAsJsonArray()) {
                JsonObject entry = element.getAsJsonObject();
                String name = entry.get("caName").getAsString();
                String path = entry.get("path").getAsString();

                if (!filter.matcher(name).find()) {
                    items.add(Map.of("name", name, "path", path));
                    items.addAll(fetchFileList(path, linkID));
                }
            }
        }

        return items;
    }

    private List<Map<String, String>> fetchUrlList(String pCaID, String linkID) throws Exception {
        JsonObject response = fetchShareInfo(pCaID, linkID);
        List<Map<String, String>> items = new ArrayList<>();

        if (response.has("coLst")) {
            for (JsonElement element : response.getAsJsonArray("coLst")) {
                JsonObject entry = element.getAsJsonObject();
                if (entry.get("coType").getAsInt() == 3) {
                    items.add(Map.of("name", entry.get("coName").getAsString(), "contentId", entry.get("coID").getAsString(), "linkID", linkID, "path", entry.get("path").getAsString()));
                }
            }
        } else if (response.has("caLst")) {
            for (JsonElement element : response.getAsJsonArray("caLst")) {
                items.addAll(fetchUrlList(element.getAsJsonObject().get("path").getAsString(), linkID));
            }
        }
        return items;
    }

    public String fetchPlayUrl(String contentId, String linkID) throws Exception {
        Map<String, Object> requestBody = Map.of("getContentInfoFromOutLinkReq", Map.of("contentId", contentId, "linkID", linkID, "account", ""), "commonAccountInfo", Map.of("account", "", "accountType", 1));


        Http.Res okResult = Http.postJson(baseUrl + "getContentInfoFromOutLink", new com.google.gson.Gson().toJson(requestBody), Map.of("Accept-Encoding", "gzip, deflate, br, zstd", "User-Agent", baseHeaders.get("User-Agent")));
        String m3u8 = safeObject(okResult.body).getAsJsonObject("data").getAsJsonObject("contentInfo").get("presentURL").getAsString();

        String m3u8Str = Http.get(m3u8, null, null).body;
        String resultUrl = m3u8;
        for (String s : m3u8Str.split("\n")) {
            if (s.contains("index.m3u8")) {
                resultUrl = s;
                break;
            }
        }
        return m3u8.split("playlist.m3u8")[0] + resultUrl;
    }

    public String get4kVideoInfo(String fid, String linkID) throws Exception {
        String auth = getAuth();
        String phone = getPhone();

        // 构建 JSON 请求体
        Map<String, Object> requestBody = new HashMap<>();
        Map<String, Object> dlFromOutLinkReqV3 = new HashMap<>();
        Map<String, Object> commonAccountInfo = new HashMap<>();

        dlFromOutLinkReqV3.put("linkID", linkID);
        dlFromOutLinkReqV3.put("account", phone);

        Map<String, Object> coIDLst = new HashMap<>();
        coIDLst.put("item", Collections.singletonList(fid));
        dlFromOutLinkReqV3.put("coIDLst", coIDLst);

        commonAccountInfo.put("account", phone);
        commonAccountInfo.put("accountType", 1);

        requestBody.put("dlFromOutLinkReqV3", dlFromOutLinkReqV3);
        requestBody.put("commonAccountInfo", commonAccountInfo);

       /* {
            "dlFromOutLinkReqV3" : {
            "linkID" : "105CpbaJQFYc6",
                    "account" : "18896781601",
                    "coIDLst" : {
                "item" : [ "DFTOdJkuAEwA1011ZpAcj1pl039202404112124392cb/Fkco6TgMKlnJwKbVul0ZKeYT5p2hIioVy" ]
            }
        },
            "commonAccountInfo" : {
            "account" : "18896781601",
                    "accountType" : 1
        }
        }*/


        // 构建请求
        Map<String, String> header = getHeader();


        Http.Res okResult = Http.postJson(baseUrl + "dlFromOutLinkV3", encrypt(new com.google.gson.Gson().toJson(requestBody)), header);
        JsonObject resultJson = safeObject(decrypt(okResult.body));
        if (resultJson.get("resultCode").getAsInt() == 0) {
            return resultJson.getAsJsonObject("data").get("redrUrl").getAsString();

        }

        // 解析 JSON 响应
        return null;
    }

    private static String getPhone() {
        String phone = base64Decode(getAuth()).split(":").length > 1 ? base64Decode(getAuth()).split(":")[1] : "";
        SpiderDebug.log("phone:" + phone);
        return phone;
    }

    private static String getAuth() {
        String auth = TokenHandler.get().getToken();
        SpiderDebug.log("auth:" + auth);
        return auth == null ? "" : auth;
    }

    public static Map<String, String> getHeader() {
        Map<String, String> header = new HashMap<>();

        header.put("X-Deviceinfo", "||3|12.27.0|safari|13.1.2|1||macos 10.15.6|1324X381|zh-cn|||");
        header.put("hcy-cool-flag", "1");
        header.put("Authorization", "Basic " + getAuth());
        header.put("Content-Type", "application/json");
        return header;
    }


    public String playerContent(String[] split, String flag) throws Exception {
        String playUrl = "";
        if (flag.contains("原画")) {
            String contentId = split[0];
            String linkID = split[1];
            playUrl = YunDrive.get().get4kVideoInfo(contentId, linkID);
            // Launcher 本地代理改由 YiDongYun provider 的 proxy+proxyUrl 承担

        } else {
            String contentId = split[0];
            String linkID = split[1];
            playUrl = YunDrive.get().fetchPlayUrl(contentId, linkID);
        }
        return Response.create().url(playUrl).format("application/octet-stream").header(getHeader()).string();
    }


    // ---------- bean.yun + YunTokenHandler 内联 ----------
    static class User {
        @com.google.gson.annotations.SerializedName("cookie")
        private String cookie;

        User(String cookie) { this.cookie = cookie; }
        String getCookie() { return cookie; }
        void setCookie(String cookie) { this.cookie = cookie; }
        void clean() { this.cookie = ""; }
    }

    static class Cache {
        @com.google.gson.annotations.SerializedName("user")
        private User user;

        static Cache objectFrom(String str) {
            try {
                Cache item = new com.google.gson.Gson().fromJson(str, Cache.class);
                return item == null ? new Cache() : item;
            } catch (Exception e) {
                return new Cache();
            }
        }

        User getUser() { return user == null ? new User("") : user; }

        void setUser(User user) {
            this.user = user;
            String text = toString();
            new Thread(() -> Path.write(new File(Path.tv(), "yun139"), text.getBytes(StandardCharsets.UTF_8))).start();
        }

        @Override
        public String toString() {
            return new com.google.gson.Gson().toJson(this);
        }
    }

    static class TokenHandler {
        private final Cache cache;

        private TokenHandler() {
            cache = Cache.objectFrom(Path.read(getCache()));
        }

        private static class Loader {
            static volatile TokenHandler INSTANCE = new TokenHandler();
        }

        static TokenHandler get() { return Loader.INSTANCE; }

        File getCache() { return new File(Path.tv(), "yun139"); }

        String getToken() {
            return cache.getUser().getCookie();
        }
    }

    // ---------- 老版 net.OkHttp/OkResult 的类内复刻 (okhttp3) ----------
    static class Http {
        private static final okhttp3.OkHttpClient CLIENT = new okhttp3.OkHttpClient.Builder()
                .dns(Spider.safeDns())
                .connectTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
                .readTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
                .writeTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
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

        private static okhttp3.Headers headers(Map<String, String> header) {
            okhttp3.Headers.Builder builder = new okhttp3.Headers.Builder();
            if (header != null) {
                for (Map.Entry<String, String> e : header.entrySet()) {
                    if (e.getKey() != null && e.getValue() != null) builder.add(e.getKey(), e.getValue());
                }
            }
            return builder.build();
        }

        private static Res execute(okhttp3.Request request) {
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
            return execute(new okhttp3.Request.Builder().url(full).headers(headers(header)).build());
        }

        static Res postJson(String url, String json, Map<String, String> header) {
            okhttp3.RequestBody body = okhttp3.RequestBody.create((json == null ? "" : json).getBytes(java.nio.charset.StandardCharsets.UTF_8), okhttp3.MediaType.get("application/json; charset=utf-8"), 0, (json == null ? "" : json).getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
            return execute(new okhttp3.Request.Builder().url(url).headers(headers(header)).post(body).build());
        }
    }

    static JsonObject safeObject(String str) {
        try {
            JsonObject obj = Json.safeObject(Json.parse(str));
            return obj == null ? new JsonObject() : obj;
        } catch (Exception e) {
            return new JsonObject();
        }
    }

    static String base64Decode(String s) {
        if (s == null || s.isEmpty()) return "";
        return new String(java.util.Base64.getMimeDecoder().decode(s), StandardCharsets.UTF_8);
    }
}
