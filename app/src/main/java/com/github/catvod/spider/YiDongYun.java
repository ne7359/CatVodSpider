package com.github.catvod.spider;

import android.content.Context;

import com.github.catvod.bean.Vod;
import com.github.catvod.crawler.Spider;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.net.Net;
import com.github.catvod.net.NetOptions;
import com.github.catvod.utils.Json;
import com.github.catvod.utils.Response;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

/**
 * @author ColaMint & Adam & FongMi
 * 移植说明: 新版 API; Result 改 Response, 老 Vod.VodPlayBuilder 类内复刻,
 * Util.encodeParam/decodeParamCompat 类内复刻,
 * 原画的 Launcher 本地代理改实例 proxy(Map)+proxyUrl()。
 */
public class YiDongYun extends Spider {

    public static final CharSequence URL_START = "yun.139";

    @Override
    public void init(Context context, String extend) throws Exception {
    }

    @Override
    public String detailContent(List<String> ids) throws Exception {
        return Response.create().vod(getVod(ids).vod).string();
    }

    private static class VodResult {
        Vod vod;
        String playUrl;
    }

    private static VodResult getVod(List<String> ids) throws Exception {
        VodPlayBuilder builder = new VodPlayBuilder();
        String vodName = "";
        Map<String, List<Map<String, String>>> result = YunDrive.get().processShareData(ids.get(0));
        List<VodPlayBuilder.PlayUrl> list = new ArrayList<>();
        for (Map.Entry<String, List<Map<String, String>>> entry : result.entrySet()) {
            vodName = entry.getKey();
            for (Map<String, String> map : entry.getValue()) {
                VodPlayBuilder.PlayUrl playUrl = new VodPlayBuilder.PlayUrl();
                playUrl.url = encodeParam(map.get("contentId"), map.get("linkID"));
                playUrl.name = map.get("name");
                list.add(playUrl);
            }
        }
        builder.append("移动(极速)", list);
        List<VodPlayBuilder.PlayUrl> list2 = new ArrayList<>();
        for (Map.Entry<String, List<Map<String, String>>> entry : result.entrySet()) {
            vodName = entry.getKey();
            for (Map<String, String> map : entry.getValue()) {
                VodPlayBuilder.PlayUrl playUrl = new VodPlayBuilder.PlayUrl();
                playUrl.url = encodeParam(map.get("path"), map.get("linkID"));
                playUrl.name = map.get("name");
                list2.add(playUrl);
            }
        }
        builder.append("移动(原画)", list2);
        VodPlayBuilder.BuildResult buildResult = builder.build();
        VodResult vodResult = new VodResult();
        vodResult.playUrl = buildResult.vodPlayUrl;
        vodResult.vod = Vod.create().id(ids.get(0)).pic("").year("").name(vodName).content("")
                .playFrom(buildResult.vodPlayFrom).playUrl(buildResult.vodPlayUrl);
        return vodResult;
    }

    @Override
    public String playerContent(String flag, String id, List<String> vipFlags) throws Exception {
        String[] params = decodeParamCompat(id, 2);
        if (params == null) return Response.notify("播放参数错误");
        if (flag.contains("原画")) {
            String playUrl = YunDrive.get().get4kVideoInfo(params[0], params[1]);
            Map<String, String> header = YunDrive.getHeader();
            return Response.create()
                    .url(proxyUrl(Map.of("pan", "yun139", "url", playUrl == null ? "" : playUrl, "header", new Gson().toJson(header))))
                    .format("application/octet-stream").header(header).string();
        }
        String playUrl = YunDrive.get().fetchPlayUrl(params[0], params[1]);
        return Response.create().url(playUrl).format("application/octet-stream").header(YunDrive.getHeader()).string();
    }

    /**
     * 獲取詳情內容視頻播放來源（多 shared_link）
     */
    public String detailContentVodPlayFrom(List<String> ids, int index) {
        List<String> playFrom = new ArrayList<>();
        int i = 0;
        for (String id : ids) {
            i++;
            playFrom.add(String.format("移动(极速)#%2d", i));
            playFrom.add(String.format("移动(原画)#%2d", i));
        }
        return String.join("$$$", playFrom);
    }

    /**
     * 獲取詳情內容視頻播放地址（多 share_link）
     */
    public String detailContentVodPlayUrl(List<String> ids) {
        List<String> playUrl = new ArrayList<>();
        for (String id : ids) {
            try {
                playUrl.add(getVod(List.of(id)).playUrl);
            } catch (Exception e) {
                SpiderDebug.log("获取播放地址出错:" + e.getMessage());
                playUrl.add("");
            }
        }
        return String.join("$$$", playUrl);
    }

    @Override
    public Object[] proxy(Map<String, String> params) throws Exception {
        String url = params.get("url");
        if (url == null || url.isEmpty())
            return new Object[]{404, "text/plain; charset=utf-8", new ByteArrayInputStream(new byte[0])};
        Map<String, String> headers = new LinkedHashMap<>();
        String headerJson = params.get("header");
        if (headerJson != null && !headerJson.isEmpty()) {
            Map<String, String> parsed = new Gson().fromJson(headerJson, TypeToken.getParameterized(Map.class, String.class, String.class).getType());
            if (parsed != null) headers.putAll(parsed);
        }
        if (params.containsKey("range")) headers.put("Range", params.get("range"));
        JsonObject options = new JsonObject();
        JsonObject headerObj = new JsonObject();
        headers.forEach(headerObj::addProperty);
        options.add("headers", headerObj);
        options.addProperty("timeout", 20000);
        CompletableFuture<Net.StreamResult> pending = net.requestStreamAsync(url, NetOptions.from(options.toString()));
        Net.StreamResult response;
        try {
            response = pending.get();
        } catch (InterruptedException e) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            throw e;
        }
        Map<String, String> respHeaders = new LinkedHashMap<>();
        response.headers.forEach((key, value) -> respHeaders.put(key,
                value instanceof List<?> values
                        ? values.stream().map(Object::toString).collect(Collectors.joining(", "))
                        : value.toString()));
        return new Object[]{response.code, response.contentType, response, respHeaders};
    }

    // 老版 Vod.VodPlayBuilder 复刻
    static class VodPlayBuilder {
        private final List<String> vodPlayFrom = new ArrayList<>();
        private final List<String> vodPlayUrl = new ArrayList<>();

        VodPlayBuilder append(String playFrom, List<PlayUrl> playUrl) {
            vodPlayFrom.add(playFrom);
            vodPlayUrl.add(toPlayUrlStr(playUrl));
            return this;
        }

        BuildResult build() {
            BuildResult buildResult = new BuildResult();
            buildResult.vodPlayFrom = String.join("$$$", vodPlayFrom);
            buildResult.vodPlayUrl = String.join("$$$", vodPlayUrl);
            return buildResult;
        }

        private String toPlayUrlStr(List<PlayUrl> playUrl) {
            List<String> list = new ArrayList<>();
            for (PlayUrl url : playUrl) list.add(url.name.replace("m3u8", "") + '$' + url.url);
            return String.join("#", list);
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

    // 老版 Util.encodeParam/decodeParamCompat 复刻
    static String encodeParam(String... values) {
        JsonArray array = new JsonArray();
        if (values != null) for (String value : values) array.add(value == null ? "" : value);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(array.toString().getBytes(StandardCharsets.UTF_8));
    }

    static String[] decodeParamCompat(String data, int size) {
        if (data != null && !data.isEmpty()) {
            try {
                JsonElement element = Json.parse(new String(Base64.getUrlDecoder().decode(data), StandardCharsets.UTF_8));
                if (element != null && element.isJsonArray() && element.getAsJsonArray().size() == size) {
                    String[] values = new String[size];
                    for (int i = 0; i < size; i++) values[i] = element.getAsJsonArray().get(i).getAsString();
                    return values;
                }
            } catch (Throwable ignored) {
            }
            String[] legacy = data.split("\\+\\+", -1);
            if (legacy.length == size) return legacy;
        }
        return null;
    }
}
