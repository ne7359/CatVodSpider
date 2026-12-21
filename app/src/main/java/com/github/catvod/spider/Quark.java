package com.github.catvod.spider;

import android.content.Context;

import com.github.catvod.bean.Vod;
import com.github.catvod.crawler.Spider;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.utils.Response;
import com.google.gson.Gson;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * @author ColaMint & Adam & FongMi
 * 移植说明: 老版 API -> 新版 API, Result -> Response, Util.decodeParamCompat -> QuarkApi 内复刻;
 * 播放代理由老版静态 Proxy 注册表改为实例 proxy(Map)+proxyUrl (builder 注入 QuarkApi)。
 * Cloud 体系下宿主调用的是 Cloud 的 proxy, 需 Cloud 按 type=video 且带 quark 标记分发到本类实例 proxy。
 */
public class Quark extends Spider {

    @Override
    public void init(Context context, String extend) throws Exception {
        QuarkApi.get().setProxyUrlBuilder(this::proxyUrl);
        QuarkApi.get().setCookie(extend);
    }

    @Override
    public String detailContent(List<String> ids) throws Exception {
        QuarkApi.get().setProxyUrlBuilder(this::proxyUrl);
        QuarkApi.ShareData shareData = QuarkApi.get().getShareData(ids.get(0));
        Vod vod = QuarkApi.get().getVod(shareData);
        return vod == null ? Response.notify("夸克分享为空或已取消") : Response.create().vod(vod).string();
    }

    @Override
    public String playerContent(String flag, String id, List<String> vipFlags) throws Exception {
        QuarkApi.get().setProxyUrlBuilder(this::proxyUrl);
        String[] params = QuarkApi.decodeParamCompat(id, 4);
        if (params == null) return Response.notify("播放参数错误");
        return QuarkApi.get().playerContent(params, flag);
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
            playFrom.add(String.format("quark原画#%02d_%02d", i, index));
            for (String s : QuarkApi.get().getPlayFormatList()) {
                playFrom.add(String.format(Locale.getDefault(), "quark" + s + "#%02d_%02d", i, index));
            }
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
            QuarkApi.ShareData shareData = QuarkApi.get().getShareData(id);
            try {
                // 新版 Vod 无 getter, 用 getVod 时缓存的播放地址 (老版这里调了两次 getVod)
                Vod vod = QuarkApi.get().getVod(shareData);
                playUrl.add(vod == null ? "" : QuarkApi.get().getLastVodPlayUrl());
            } catch (Exception e) {
                SpiderDebug.log("获取播放地址出错:" + e.getMessage());
                playUrl.add("");
            }
        }
        return String.join("$$$", playUrl);
    }

    @Override
    public Object[] proxy(Map<String, String> params) throws Exception {
        QuarkApi.get().setProxyUrlBuilder(this::proxyUrl);
        String type = params.get("type");
        if (!"video".equals(type) && params.get("url") == null) return null;
        String url = QuarkApi.base64Decode(params.get("url"));
        Map<String, String> header = new Gson().fromJson(QuarkApi.base64Decode(params.get("header")), Map.class);
        return QuarkApi.get().proxyVideo(params, url, header == null ? new HashMap<>() : header);
    }

    /** 老版静态入口签名保留, 供仍按 do=quark 分发的代码调用。 */
    public static Object[] proxy(Map<String, String> params, String url, Map<String, String> header) throws Exception {
        String type = params.get("type");
        if ("video".equals(type)) return QuarkApi.get().proxyVideo(params, url, header);
        return null;
    }
}
