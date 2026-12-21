package com.github.catvod.spider;

import android.content.Context;

import com.github.catvod.crawler.Spider;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.net.Net;
import com.github.catvod.net.NetOptions;
import com.github.catvod.utils.Response;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

/**
 * @author lushunming
 * 移植说明: 新版 API; Result 改 Response,
 * Launcher 本地代理改实例 proxy(Map)+proxyUrl()。
 */
public class Pan123 extends Spider {

    @Override
    public void init(Context context, String extend) throws Exception {
        if (extend != null && !extend.isBlank()) {
            // Pan123Api.INSTANCE.setAuth(extend);
        }
    }

    @Override
    public String detailContent(List<String> ids) throws Exception {
        Map<String, String> shareData = Pan123Api.INSTANCE.getShareData(ids.get(0));
        return Response.create().vod(Pan123Api.INSTANCE.getVod(shareData.get("key"), shareData.get("sharePwd"))).string();
    }

    @Override
    public String playerContent(String flag, String id, List<String> vipFlags) throws Exception {
        String url = Pan123Api.INSTANCE.getDownloadUrl(id);
        if (url == null) return Response.notify("播放参数错误");
        Map<String, String> header = Pan123Api.getPlayHeaders();
        return Response.create()
                .url(proxyUrl(Map.of("pan", "pan123", "url", url, "header", new Gson().toJson(header))))
                .format("application/octet-stream").header(header).string();
    }

    /**
     * 獲取詳情內容視頻播放來源（多 shared_link）
     */
    public String detailContentVodPlayFrom(List<String> ids, int index) {
        List<String> playFrom = new ArrayList<>();
        for (int i = 1; i <= ids.size(); i++) {
            for (String s : Pan123Api.INSTANCE.getPlayFormatList()) {
                playFrom.add(String.format(Locale.getDefault(), "pan123" + s + "#%02d_%02d", i, index));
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
            Map<String, String> shareData = Pan123Api.INSTANCE.getShareData(id);
            try {
                playUrl.add(Pan123Api.INSTANCE.getVodPlayUrl(shareData.get("key"), shareData.get("sharePwd")));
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
}
