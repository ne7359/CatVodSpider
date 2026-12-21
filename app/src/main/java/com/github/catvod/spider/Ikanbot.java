package com.github.catvod.spider;

/*
 * 移植说明: 由老版 API (lushunming/AndroidCatVodSpider) 移植到新版 FongMi API;
 * 封面图 ProxyVideo 改实例 proxy(Map)+proxyUrl, Util.webHeaders 类内复刻。
 */

import com.github.catvod.bean.Class;
import com.github.catvod.bean.Vod;
import com.github.catvod.crawler.Spider;
import com.github.catvod.net.Net;
import com.github.catvod.net.NetOptions;
import com.github.catvod.utils.Response;
import com.github.catvod.utils.Util;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

public class Ikanbot extends Spider {

    private static final String siteUrl = "https://v.ikanbot.com";
    private static final String cateUrl = siteUrl + "/hot";
    private static final String detailUrl = siteUrl + "/play/";
    private static final String searchUrl = siteUrl + "/search?q=";

    private HashMap<String, String> getHeaders() {
        HashMap<String, String> headers = new HashMap<>();
        headers.put("User-Agent", Util.CHROME);
        return headers;
    }

    // 老版 Util.webHeaders(referer) 类内复刻 (老版用共享静态 Map 并改 Referer,
    // 这里每次新建, 内容一致)
    private static HashMap<String, String> webHeaders(String referer) {
        HashMap<String, String> map = new HashMap<>();
        map.put("Content-Type", "text/plain;charset=UTF-8");
        map.put("Accept-Language", "zh-CN,zh;q=0.8,zh-TW;q=0.7,zh-HK;q=0.5,en-US;q=0.3,en;q=0.2");
        map.put("Connection", "keep-alive");
        map.put("User-Agent", Util.CHROME);
        map.put("Accept", "*/*");
        URI uri = URI.create(referer);
        map.put("Referer", uri.getScheme() + "://" + uri.getHost());
        return map;
    }

    private List<Vod> parseVods(Document doc) {
        List<Vod> list = new ArrayList<>();
        for (Element element : doc.select("a.item")) {
            String pic = element.select("img").attr("data-src");
            String url = element.attr("href");
            String name = element.select("img").attr("alt");
            String id = url.split("/")[2];
            list.add(Vod.create().id(id).name(name).pic(buildProxyUrl(pic, webHeaders(pic))));
        }
        return list;
    }

    @Override
    public String homeContent(boolean filter) throws Exception {
        List<Class> classes = new ArrayList<>();
        String[] typeIdList = {"/index-movie-热门", "/index-tv-热门", "/index-tv-国产剧", "/index-tv-韩剧"};
        String[] typeNameList = {"热门电影", "热门剧集", "国产剧", "韩剧"};
        for (int i = 0; i < typeNameList.length; i++) {
            classes.add(Class.create().id(typeIdList[i]).name(typeNameList[i]));
        }
        Document doc = Jsoup.parse(net.get(siteUrl + "/billboard.html", getHeaders()));
        List<Vod> list = new ArrayList<>();
        for (Element element : doc.select("div.item-root")) {
            String pic = element.select("img").attr("data-src");
            String url = element.select("a").attr("href");
            String name = element.select("img").attr("alt");
            try {
                String id = url.split("/")[2];
                list.add(Vod.create().id(id).name(name).pic(buildProxyUrl(pic, webHeaders(pic))));
            } catch (Exception e) {
            }
        }
        return Response.create().classes(classes).vods(list).string();
    }

    @Override
    public String categoryContent(String tid, String pg, boolean filter, HashMap<String, String> extend) throws Exception {
        String target = cateUrl + tid;
        if (!"1".equals(pg)) {
            target = target + "-p-" + pg;
        }
        Document doc = Jsoup.parse(net.get(target.concat(".html"), getHeaders()));
        List<Vod> list = parseVods(doc);
        int total = (Integer.parseInt(pg) + 1) * 24;
        return Response.create().vods(list)
                .page(Integer.parseInt(pg), Integer.parseInt(pg) + 1, 24, total)
                .string();
    }

    @Override
    public String detailContent(List<String> ids) throws Exception {
        Document doc = Jsoup.parse(net.get(detailUrl.concat(ids.get(0)), getHeaders()));
        String name = doc.select("h1").text();
        String pic = doc.select("meta[property=og:image]").attr("content");
        Elements desc = doc.select("div.detail > h3");
        String year = desc.get(1).text();
        String area = desc.get(2).text();
        String actor = desc.get(3).text();

        String current_id = doc.select("input#current_id").attr("value");
        String e_token = doc.select("input#e_token").attr("value");
        String mtype = doc.select("input#mtype").attr("value");
        String tks = get_tks(current_id, e_token);
        String url = siteUrl + "/api/getResN?videoId=" + ids.get(0) + "&mtype=" + mtype + " &token=" + tks;
        String data = net.get(url, getHeaders());
        Gson gson = new Gson();
        JsonObject jsonObject = gson.fromJson(data, JsonObject.class);
        JsonArray array = jsonObject.getAsJsonObject("data").getAsJsonArray("list");
        String PlayFrom = "";
        String PlayUrl = "";
        for (JsonElement element : array) {
            // 使用正则表达式匹配 "flag" 和 "url"
            Pattern pattern = Pattern.compile("\\\"flag\\\":\\\"(.*?)\\\",\\\"url\\\":\\\"(.*?)\\\"");
            Matcher matcher = pattern.matcher(String.valueOf(element.getAsJsonObject().get("resData")).replace("\\", ""));
            String flag = "";
            String liUrl = "";
            // 提取匹配到的内容
            if (matcher.find()) {
                flag = matcher.group(1);
                liUrl = matcher.group(2);
            }
            if (!"".equals(PlayFrom)) {
                PlayFrom = PlayFrom + "$$$" + flag;
            } else {
                PlayFrom = PlayFrom + flag;
            }
            if (!"".equals(PlayUrl)) {
                PlayUrl = PlayUrl + "$$$" + liUrl.replace("$" + flag, "");
            } else {
                PlayUrl = PlayUrl + liUrl.replace("$" + flag, "");
            }
        }
        Vod vod = Vod.create()
                .id(ids.get(0))
                .pic(buildProxyUrl(pic, webHeaders(pic)))
                .year(year)
                .actor(actor)
                .area(area)
                .name(name)
                .playFrom(PlayFrom)
                .playUrl(PlayUrl.replace("##", "#").replace("#$$$", "$$$"));
        return Response.create().vod(vod).string();
    }

    @Override
    public String searchContent(String key, boolean quick) throws Exception {
        Document doc = Jsoup.parse(net.get(searchUrl.concat(URLEncoder.encode(key, "UTF-8")), getHeaders()));
        List<Vod> list = new ArrayList<>();
        for (Element element : doc.select("a.cover-link")) {
            String pic = element.select("img").attr("data-src");
            String url = element.attr("href");
            String name = element.select("img").attr("alt");
            String id = url.split("/")[2];
            list.add(Vod.create().id(id).name(name).pic(buildProxyUrl(pic, webHeaders(pic))));
        }
        return Response.create().vods(list).string();
    }

    @Override
    public String playerContent(String flag, String id, List<String> vipFlags) throws Exception {
        return Response.create().url(id).header(getHeaders()).string();
    }

    public String get_tks(String current_id, String e_token) {
        System.out.printf("current_id " + current_id);
        System.out.printf("e_token " + e_token);
        if ("".equals(current_id) || "".equals(e_token)) {
            return "";
        }
        String[] list = new String[4];
        int idLength = current_id.length();
        String subString = current_id.substring(idLength - 4, idLength);
        for (int i = 0; i < subString.length(); i++) {
            int num = Character.getNumericValue(subString.charAt(i));
            int begin = num % 3 + 1;
            list[i] = e_token.substring(begin, begin + 8);
            e_token = e_token.substring(begin + 8);
        }
        StringBuilder v_tks = new StringBuilder();
        for (String string : list) {
            v_tks.append(string);
        }
        return v_tks.toString();
    }

    // ---- 老版 ProxyVideo.buildCommonProxyUrl 改实例 proxy 模式 (封面图) ----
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
