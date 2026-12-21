package com.github.catvod.spider;

import android.content.Context;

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
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

/**
 * @author lushunming
 * 移植说明: 新版 API; Result 改 Response, Util.decodeParamCompat 类内复刻,
 * Launcher 本地代理改实例 proxy(Map)+proxyUrl()。
 */
public class TianYi extends Spider {

    @Override
    public void init(Context context, String extend) throws Exception {
        TianyiApi.get().setCookie(extend);
    }

    @Override
    public String detailContent(List<String> ids) throws Exception {
        TianyiApi.ShareData shareData = TianyiApi.get().getShareData(ids.get(0), "");
        return Response.create().vod(TianyiApi.get().getVod(shareData)).string();
    }

    @Override
    public String playerContent(String flag, String id, List<String> vipFlags) throws Exception {
        String[] params = decodeParamCompat(id, 2);
        if (params == null) return Response.notify("播放参数错误");
        String playUrl = TianyiApi.get().getDownloadUrl(params);
        Map<String, String> header = TianyiApi.get().getPlayHeaders();
        return Response.create()
                .url(proxyUrl(Map.of("pan", "tianyi", "url", playUrl, "header", new Gson().toJson(header))))
                .format("application/octet-stream").header(header).string();
    }

    /**
     * 獲取詳情內容視頻播放來源（多 shared_link）
     */
    public String detailContentVodPlayFrom(List<String> ids, int index) {
        List<String> playFrom = new ArrayList<>();
        for (int i = 1; i <= ids.size(); i++) {
            for (String s : TianyiApi.get().getPlayFormatList()) {
                playFrom.add(String.format(Locale.getDefault(), "天意" + s + "#%02d_%02d", i, index));
            }
        }
        return String.join("$$$", playFrom);
    }

    /**
     * 獲取詳情內容視頻播放地址（多 share_link）
     */
    public String detailContentVodPlayUrl(List<String> ids) {
        List<String> playUrl = new ArrayList<>();
        for (String id : ids) {
            TianyiApi.ShareData shareData = TianyiApi.get().getShareData(id, "");
            try {
                playUrl.add(TianyiApi.get().getVodPlayUrl(shareData));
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

    // 老版 Util.decodeParam/decodeParamCompat 复刻
    static String[] decodeParamCompat(String data, int size) {
        String[] values = decodeParam(data, size);
        if (values != null) return values;
        if (data == null || data.isEmpty()) return null;
        String[] legacy = data.split("\\+\\+", -1);
        return legacy.length == size ? legacy : null;
    }

    private static String[] decodeParam(String data, int size) {
        if (data == null || data.isEmpty()) return null;
        try {
            byte[] bytes = Base64.getUrlDecoder().decode(data);
            JsonElement element = Json.parse(new String(bytes, StandardCharsets.UTF_8));
            if (element == null || !element.isJsonArray()) return null;
            JsonArray array = element.getAsJsonArray();
            if (array.size() != size) return null;
            String[] values = new String[size];
            for (int i = 0; i < size; i++) values[i] = array.get(i).getAsString();
            return values;
        } catch (Throwable e) {
            return null;
        }
    }
}
