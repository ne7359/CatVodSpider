package com.github.catvod.spider;

import android.content.Context;

import com.github.catvod.bean.Vod;
import com.github.catvod.crawler.Spider;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.utils.Json;
import com.github.catvod.utils.Response;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;

import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import okhttp3.Headers;
import okhttp3.OkHttpClient;
import okhttp3.Request;

/**
 * @author ColaMint & Adam & FongMi
 * 移植说明（老版 API -> 新版 FongMi API，原 BaiDuPan.kt 翻 Java）：
 * Result.string->Response，Util.base64Decode 类内复刻，runBlocking 去掉（逻辑本为同步）；
 * 老版 Launcher.buildProxyUrl 本地代理改实例 proxy()+proxyUrl() 模式，
 * 原 companion 静态 proxy(params) 改为实例 proxy 覆盖（type=video 转发直链并带 header）。
 */
public class BaiDuPan extends Spider {

    public static String URL_START = "https://pan.baidu.com";

    private Context context;

    @Override
    public void init(Context context, String extend) throws Exception {
        this.context = context;
        BaiduDrive.setCookie(extend);
    }

    /**
     * ids 為 share_link
     */
    @Override
    public String detailContent(List<String> ids) throws Exception {
        Vod vod = BaiduDrive.getVod(ids.get(0));
        return Response.create().vod(vod).string();
    }

    @Override
    public String playerContent(String flag, String id, List<String> vipFlags) throws Exception {
        JsonObject data = safeObject(new String(Base64.getDecoder().decode(id), Charset.defaultCharset()));
        Map<String, Object> play = BaiduDrive.getVideoUrl(data, flag);
        Object url = play.get("url");
        if (url == null || String.valueOf(url).isEmpty()) {
            // 老版此处会因 header 为 null 崩溃；新版返回错误提示
            Object msg = play.get("msg");
            return Response.notify(msg == null ? "Error retrieving video URL" : String.valueOf(msg));
        }
        @SuppressWarnings("unchecked")
        Map<String, String> header = (Map<String, String>) play.get("header");
        if (header == null) header = Map.of();
        // 老版 Result.get().url(Launcher.buildProxyUrl(url, header)).octet().header(header)
        Map<String, String> params = new HashMap<>();
        params.put("type", "video");
        params.put("pan", "bd");
        params.put("url", String.valueOf(url));
        params.put("header", new Gson().toJson(header));
        return Response.create().url(proxyUrl(params)).header(header).string();
    }

    /**
     * 獲取詳情內容視頻播放來源（多 shared_link）
     *
     * @param ids   share_link 集合
     * @param index
     * @return 詳情內容視頻播放來源
     */
    public String detailContentVodPlayFrom(List<String> ids, int index) {
        List<String> playFrom = new ArrayList<>();
        for (int i = 1; i <= ids.size(); i++) {
            playFrom.add(String.format(Locale.getDefault(), "BD原画" + "#%02d_%02d", i, index));
        }
        return String.join("$$$", playFrom);
    }

    /**
     * 獲取詳情內容視頻播放地址（多 share_link）
     *
     * @param ids share_link 集合
     * @return 詳情內容視頻播放地址
     */
    public String detailContentVodPlayUrl(List<String> ids) {
        List<String> playUrl = new ArrayList<>();
        for (String id : ids) {
            try {
                playUrl.add(BaiduDrive.getPlayUrl(id));
            } catch (Exception e) {
                SpiderDebug.log("获取播放地址出错:" + e.getMessage());
                playUrl.add("");
            }
        }
        return String.join("$$$", playUrl);
    }

    /**
     * 本地代理转发播放直链（带取链时的 header，如 UA/Cookie）。
     * 老版 BaiduDrive.proxyVideo 返回空数组、实际转发由 Launcher 代理完成；新版在此实现转发。
     */
    @Override
    public Object[] proxy(Map<String, String> params) throws Exception {
        if (!"video".equals(params.get("type"))) return new Object[0];
        String url = params.get("url");
        if (url == null || url.isEmpty()) return new Object[0];
        Map<String, String> header = new Gson().fromJson(
                params.getOrDefault("header", "{}"),
                TypeToken.getParameterized(Map.class, String.class, String.class).getType());
        Request.Builder builder = new Request.Builder().url(url);
        if (header != null && !header.isEmpty()) builder.headers(Headers.of(header));
        if (params.containsKey("range")) builder.header("Range", params.get("range"));
        okhttp3.Response response = new OkHttpClient().newCall(builder.build()).execute();
        Map<String, String> respHeaders = new HashMap<>();
        for (String name : response.headers().names()) respHeaders.put(name, response.headers().get(name));
        String contentType = response.header("Content-Type");
        return new Object[]{response.code(),
                contentType == null ? "application/octet-stream" : contentType,
                response.body() == null ? null : response.body().byteStream(),
                respHeaders};
    }

    private static JsonObject safeObject(String json) {
        JsonObject obj = Json.safeObject(Json.parse(json == null ? "" : json));
        return obj == null ? new JsonObject() : obj;
    }
}
