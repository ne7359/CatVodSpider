package com.github.catvod.spider;

import android.content.Context;

import com.github.catvod.bean.Vod;
import com.github.catvod.crawler.Spider;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.utils.Response;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * @author ColaMint & Adam & FongMi
 * 移植说明: 老版 API -> 新版 API, Result -> Response, Util.decodeParamCompat -> UCApi 内复刻;
 * 播放代理由老版静态 Proxy 地址改为实例 proxy(Map)+proxyUrl (builder 注入 UCApi)。
 * Cloud 体系下宿主调用的是 Cloud 的 proxy, 需 Cloud 按 type=video 且带 uc 标记分发到本类实例 proxy。
 */
public class UC extends Spider {

    @Override
    public void init(Context context, String extend) throws Exception {
        UCApi.get().setProxyUrlBuilder(this::proxyUrl);
        UCApi.get().setCookie(extend);
    }

    @Override
    public String detailContent(List<String> ids) throws Exception {
        UCApi.get().setProxyUrlBuilder(this::proxyUrl);
        UCApi.ShareData shareData = UCApi.get().getShareData(ids.get(0));
        Vod vod = UCApi.get().getVod(shareData);
        return vod == null ? Response.notify("UC分享为空或已取消") : Response.create().vod(vod).string();
    }

    @Override
    public String playerContent(String flag, String id, List<String> vipFlags) throws Exception {
        UCApi.get().setProxyUrlBuilder(this::proxyUrl);
        String[] params = UCApi.decodeParamCompat(id, 4);
        if (params == null) return Response.notify("播放参数错误");
        String playContent = UCApi.get().playerContent(params, flag);
        SpiderDebug.log("playContent:" + playContent);
        return playContent;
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
            playFrom.add("uc原画" + i + index);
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
                UCApi.ShareData shareData = UCApi.get().getShareData(id);
                // 新版 Vod 无 getter, 用 getVod 时缓存的播放地址 (老版这里调了两次 getVod)
                Vod vod = UCApi.get().getVod(shareData);
                playUrl.add(vod == null ? "" : UCApi.get().getLastVodPlayUrl());
            } catch (Exception e) {
                SpiderDebug.log("获取播放地址出错:" + e.getMessage());
                playUrl.add("");
            }
        }
        return String.join("$$$", playUrl);
    }

    @Override
    public Object[] proxy(Map<String, String> params) throws Exception {
        UCApi.get().setProxyUrlBuilder(this::proxyUrl);
        String type = params.get("type");
        if ("video".equals(type) || params.get("url") != null) return UCApi.get().proxyVideo(params);
        return null;
    }
}
