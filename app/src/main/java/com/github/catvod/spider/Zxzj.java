package com.github.catvod.spider;/*
/**

@auther lushunming
 * 移植说明: 由老版 API (lushunming/AndroidCatVodSpider) 移植到新版 FongMi API;
 * ProxyVideo 改实例 proxy(Map)+proxyUrl, Notify 提示去掉 (新版无宿主 Toast 入口)。
 */

import com.github.catvod.bean.Class;
import com.github.catvod.bean.Vod;
import com.github.catvod.crawler.Spider;
import com.github.catvod.net.Net;
import com.github.catvod.net.NetOptions;
import com.github.catvod.utils.Response;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;

import org.json.JSONObject;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

import java.io.ByteArrayInputStream;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

public class Zxzj extends Spider {

    private final String siteUrl = "http://zxzj.shop";

    private Map<String, String> getHeader() {
        Map<String, String> header = new HashMap<>();
        header.put("User-Agent", "Mozilla/5.0 (iPhone; CPU iPhone OS 16_3 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) CriOS/100.0.4896.77 Mobile/15E148 Safari/604.1");
        header.put("Connection", "keep-alive");
        header.put("Referer", "http://zxzj.shop/");
        header.put("sec-fetch-dest", "iframe");
        header.put("sec-fetch-mode", "navigate");
        header.put("sec-fetch-site", "cross-site");
        return header;
    }

    private Map<String, String> getVideoHeader() {
        Map<String, String> header = new HashMap<>();
        header.put("Accept", "*/*");
        header.put("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8,zh-TW;q=0.7,de;q=0.6");
        header.put("Cache-Control", "no-cache");
        header.put("Connection", "keep-alive");
        header.put("Pragma", "no-cache");
        header.put("Sec-Fetch-Dest", "video");
        header.put("Sec-Fetch-Mode", "no-cors");
        header.put("Sec-Fetch-Site", "cross-site");
        header.put("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36");
        return header;
    }

    @Override
    public String homeContent(boolean filter) throws Exception {
        List<Vod> list = new ArrayList<>();
        List<Class> classes = new ArrayList<>();
        Document doc = Jsoup.parse(net.get(siteUrl));
        for (Element div : doc.select(".stui-header__menu > li ")) {
            classes.add(Class.create().id(div.select(" a").attr("href")).name(div.select(" a").text()));
        }
        getVods(list, doc);
        return Response.create().classes(classes).vods(list).string();
    }

    private void getVods(List<Vod> list, Document doc) {
        for (Element div : doc.select(".stui-vodlist >li")) {
            String id = div.select(".stui-vodlist__box > a.stui-vodlist__thumb").attr("href");
            String name = div.select(".stui-vodlist__detail >h4.title > a").text();
            String pic = div.select(".stui-vodlist__box > a.stui-vodlist__thumb").attr("data-original");
            if (pic.isEmpty()) pic = div.select("img").attr("src");
            String remark = div.select(".stui-vodlist__box > a.stui-vodlist__thumb > span").text();
            list.add(Vod.create().id(id).name(name).pic(pic).remarks(remark));
        }
    }

    @Override
    public String categoryContent(String tid, String pg, boolean filter, HashMap<String, String> extend) throws Exception {
        List<Vod> list = new ArrayList<>();
        String[] arr = tid.split("\\.");
        String target = siteUrl + arr[0] + "-" + pg + ".html";
        String html = net.get(target);
        Document doc = Jsoup.parse(html);
        getVods(list, doc);
        int total = Integer.MAX_VALUE;
        return Response.create().vods(list)
                .page(Integer.parseInt(pg), total / 12 + ((total % 12) > 0 ? 1 : 0), 12, total)
                .string();
    }

    @Override
    public String detailContent(List<String> ids) throws Exception {
        Document doc = Jsoup.parse(net.get(this.siteUrl + ids.get(0), getHeader()));
        Elements sources = Objects.requireNonNull(doc.select("ul.stui-content__playlist").first()).children();
        StringBuilder vod_play_url = new StringBuilder();
        StringBuilder vod_play_from = new StringBuilder("在线之家").append("$$$");
        for (int i = 0; i < sources.size(); i++) {
            String href = sources.get(i).select("a").attr("href");
            String text = sources.get(i).text();
            vod_play_url.append(text).append("$").append(href);
            boolean notLastEpisode = i < sources.size() - 1;
            vod_play_url.append(notLastEpisode ? "#" : "$$$");
        }
        String title = doc.select(" .stui-content__detail > h1").text();
        String classifyName = doc.select(".stui-content__detail > p:nth-child(1)").text();
        String year = doc.select(".stui-content__detail > p:nth-child(1)").text();
        String area = doc.select(".stui-content__detail > p:nth-child(1)").text();
        String remark = doc.select(".stui-content__detail > p:nth-child(1)").text();
        String vodPic = doc.select(" div.stui-content__thumb > a > img").attr("data-original");
        String director = doc.select(".stui-content__detail > p:nth-child(3)").text();
        String actor = doc.select(".stui-content__detail > p:nth-child(2)").text();
        String brief = doc.select(".detail-sketch").text();
        Vod vod = Vod.create()
                .id(ids.get(0))
                .year(year)
                .name(title)
                .area(area)
                .actor(actor)
                .pic(vodPic)
                .remarks(remark)
                .content(brief)
                .director(director)
                .typeName(classifyName)
                .playFrom(vod_play_from.toString())
                .playUrl(vod_play_url.toString());
        return Response.create().vod(vod).string();
    }

    @Override
    public String searchContent(String key, boolean quick) throws Exception {
        String searchUrl = siteUrl + "/vodsearch/-------------.html?wd=" + key + "&submit=";
        String html = net.get(searchUrl);
        // 老版此处 Notify.show("在线之家资源需要人机验证"), 新版无宿主提示入口, 去掉提示继续解析
        Document document = Jsoup.parse(html);
        List<Vod> list = new ArrayList<>();
        for (Element div : document.select(".stui-vodlist__media >li")) {
            String id = div.select("a.stui-vodlist__thumb").attr("href");
            String name = div.select(".detail >h3.title > a").text();
            String pic = div.select("a.stui-vodlist__thumb").attr("data-original");
            if (pic.isEmpty()) pic = div.select("img").attr("src");
            String remark = div.select("a.stui-vodlist__thumb > span.pic-text").text();
            list.add(Vod.create().id(id).name(name).pic(pic).remarks(remark));
        }
        return Response.create().vods(list).string();
    }

    @Override
    public String playerContent(String flag, String id, List<String> vipFlags) throws Exception {
        String content = net.get(this.siteUrl + id, getHeader());
        Matcher matcher = Pattern.compile("player_aaaa=(.*?)</script>").matcher(content);
        String json = matcher.find() ? matcher.group(1) : "";
        JSONObject player = new JSONObject(json);
        String realUrl = player.getString("url");
        if (realUrl.indexOf("m3u8") > -1) {
            return Response.create().url(realUrl).header(getVideoHeader()).string();
        }
        String videoContent = net.get(realUrl, getHeader());
        Matcher matcher2 = Pattern.compile("result_v2 =(.*?);").matcher(videoContent);
        String json2 = matcher2.find() ? matcher2.group(1) : "";
        JSONObject jsonObject = new JSONObject(json2);
        String encodedStr = jsonObject.getString("data");
        realUrl = new String(new BigInteger(new StringBuilder(encodedStr).reverse().toString(), 16).toByteArray());
        Map<String, String> header = getVideoHeader();
        String temp = decodeStr(realUrl);
        return Response.create().url(buildProxyUrl(temp, header)).header(getVideoHeader()).string();
    }

    String decodeStr(String _0x267828) {
        int _0x5cd2b5 = (_0x267828.length() - 7) / 2;
        String _0x2191ed = _0x267828.substring(0, _0x5cd2b5);
        String _0x35a256 = _0x267828.substring(_0x5cd2b5 + 7);
        return _0x2191ed + _0x35a256;
    }

    // ---- 老版 ProxyVideo.buildCommonProxyUrl 改实例 proxy 模式 ----
    private String buildProxyUrl(String url, Map<String, String> headers) {
        return proxyUrl(Map.of("url", url, "header", new Gson().toJson(headers)));
    }

    @Override
    public Object[] proxy(Map<String, String> params) throws Exception {
        String url = params.get("url");
        if (url == null || url.isEmpty())
            return new Object[]{404, "text/plain; charset=utf-8", new ByteArrayInputStream(new byte[0])};
        Map<String, String> headers = new LinkedHashMap<>();
        String headerJson = params.get("header");
        if (headerJson != null && !headerJson.isEmpty()) {
            Map<String, String> parsed = new Gson().fromJson(headerJson,
                    TypeToken.getParameterized(Map.class, String.class, String.class).getType());
            if (parsed != null) headers.putAll(parsed);
        }
        if (params.containsKey("range")) headers.put("Range", params.get("range"));
        JsonObject options = new JsonObject();
        JsonObject headerObj = new JsonObject();
        headers.forEach(headerObj::addProperty);
        options.add("headers", headerObj);
        options.addProperty("timeout", 20000);
        CompletableFuture<Net.StreamResult> pending =
                net.requestStreamAsync(url, NetOptions.from(options.toString()));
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
