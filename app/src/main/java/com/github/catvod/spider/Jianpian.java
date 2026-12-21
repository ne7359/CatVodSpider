package com.github.catvod.spider;

// 移植自老版 API (lushunming/AndroidCatVodSpider) 到新版 FongMi API, 逻辑保持一致.
// 老版 bean/jianpian 子包 (Data/Detail/Resp/Search) 的解析逻辑已内联到本文件, 不新增 bean 文件.

import android.content.Context;

import com.github.catvod.bean.Class;
import com.github.catvod.bean.Filter;
import com.github.catvod.bean.Value;
import com.github.catvod.bean.Vod;
import com.github.catvod.crawler.Spider;
import com.github.catvod.utils.Response;
import com.github.catvod.utils.Util;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Qile
 */
public class Jianpian extends Spider {

    private String siteUrl = "https://ev5356.970xw.com";
    private String imgDomain;
    private String extend;

    private Map<String, String> getHeader() {
        Map<String, String> headers = new HashMap<>();
        headers.put("User-Agent", "Mozilla/5.0 (Linux; Android 9; V2196A Build/PQ3A.190705.08211809; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/91.0.4472.114 Mobile Safari/537.36;webank/h5face;webank/1.0;netType:NETWORK_WIFI;appVersion:416;packageName:com.jp3.xg3");
        headers.put("Referer", siteUrl);
        return headers;
    }

    @Override
    public void init(Context context, String extend) throws Exception {
        this.extend = extend;
        JsonObject domains = new Gson().fromJson(net.get("https://dns.alidns.com/resolve?name=swrdsfeiujo25sw.cc&type=TXT"), JsonObject.class);
        String parts = domains.getAsJsonArray("Answer").get(0).getAsJsonObject().get("data").getAsString();
        parts = parts.replace("\"", "");
        String[] domain = parts.split(",");
        for (String d : domain) {
            siteUrl = "https://wangerniu." + d;
            String json = net.get(siteUrl + "/api/appAuthConfig");
            if (!json.isEmpty()) {
                JsonObject root = new Gson().fromJson(json, JsonObject.class);
                imgDomain = root.getAsJsonObject("data").get("imgDomain").getAsString();
                break;
            }
        }
    }

    @Override
    public String homeContent(boolean filter) throws Exception {
        List<Class> classes = new ArrayList<>();
        List<String> typeIds = Arrays.asList("1", "2", "3", "4", "50", "99");
        List<String> typeNames = Arrays.asList("電影", "電視劇", "動漫", "綜藝", "紀錄片", "Netflix");
        for (int i = 0; i < typeIds.size(); i++) classes.add(Class.create().id(typeIds.get(i)).name(typeNames.get(i)));
        return Response.create().classes(classes).filters(parseFilters(net.get(extend))).string();
    }

    @Override
    public String homeVideoContent() {
        List<Vod> list = new ArrayList<>();
        String url = siteUrl + "/api/slide/list?pos_id=88";
        for (JsonElement data : dataArray(net.get(url, getHeader()))) list.add(homeVod(data.getAsJsonObject()));
        return Response.create().vods(list).string();
    }

    @Override
    public String categoryContent(String tid, String pg, boolean filter, HashMap<String, String> extend) throws Exception {
        if (tid.endsWith("/{pg}")) return searchContent(tid.split("/")[0], pg);
        if (tid.equals("50") || tid.equals("99") || tid.equals("111")) {
            List<Vod> list = new ArrayList<>();
            String url = siteUrl + String.format("/api/dyTag/list?category_id=%s&page=%s", tid, pg);
            for (JsonElement data : dataArray(net.get(url, getHeader())))
                for (JsonElement dataList : array(data.getAsJsonObject(), "dataList")) list.add(vod(dataList.getAsJsonObject()));
            return Response.create().page().vods(list).string();
        } else {
            List<Vod> list = new ArrayList<>();
            HashMap<String, String> ext = new HashMap<>();
            if (extend != null && !extend.isEmpty()) ext.putAll(extend);
            String area = ext.get("area") == null ? "0" : ext.get("area");
            String year = ext.get("year") == null ? "0" : ext.get("year");
            String by = ext.get("by") == null ? "updata" : ext.get("by");
            String url = siteUrl + String.format("/api/crumb/list?fcate_pid=%s&area=%s&year=%s&type=0&sort=%s&page=%s&category_id=", tid, area, year, by, pg);
            for (JsonElement data : dataArray(net.get(url, getHeader()))) list.add(vod(data.getAsJsonObject()));
            return Response.create().vods(list).string();
        }
    }

    @Override
    public String detailContent(List<String> ids) throws Exception {
        String url = siteUrl + "/api/video/detailv2?id=" + ids.get(0);
        JsonObject data = dataObject(net.get(url, getHeader()));
        Vod vod = vod(data);
        vod.playFrom(getVodFrom(data));
        vod.year(str(data, "year"));
        vod.area(str(data, "area"));
        vod.typeName(getValues(data, "types", false));
        vod.actor(getValues(data, "actors", true));
        vod.playUrl(getVodUrl(data));
        vod.director(getValues(data, "directors", true));
        vod.content(str(data, "description").replace("　", ""));
        return Response.create().vod(vod).string();
    }

    @Override
    public String playerContent(String flag, String id, List<String> vipFlags) throws Exception {
        return Response.create().url(id).header(getHeader()).string();
    }

    @Override
    public String searchContent(String key, boolean quick) throws Exception {
        return searchContent(key, "1");
    }

    @Override
    public String searchContent(String key, boolean quick, String pg) throws Exception {
        return searchContent(key, pg);
    }

    public String searchContent(String key, String pg) throws Exception {
        List<Vod> list = new ArrayList<>();
        String url = siteUrl + String.format("/api/v2/search/videoV2?key=%s&category_id=88&page=%s&pageSize=20", URLEncoder.encode(key), pg);
        for (JsonElement data : dataArray(net.get(url, getHeader()))) list.add(vod(data.getAsJsonObject()));
        return Response.create().vods(list).string();
    }

    // ---- 以下为老版 bean/jianpian (Data/Detail/Resp/Search) 解析逻辑的内联复刻 ----

    private JsonArray dataArray(String json) {
        try {
            JsonElement data = JsonParser.parseString(json).getAsJsonObject().get("data");
            return data != null && data.isJsonArray() ? data.getAsJsonArray() : new JsonArray();
        } catch (Exception e) {
            return new JsonArray();
        }
    }

    private JsonObject dataObject(String json) {
        try {
            JsonElement data = JsonParser.parseString(json).getAsJsonObject().get("data");
            return data != null && data.isJsonObject() ? data.getAsJsonObject() : new JsonObject();
        } catch (Exception e) {
            return new JsonObject();
        }
    }

    private JsonArray array(JsonObject object, String key) {
        JsonElement element = object.get(key);
        return element != null && element.isJsonArray() ? element.getAsJsonArray() : new JsonArray();
    }

    private String str(JsonObject object, String key) {
        JsonElement element = object.get(key);
        return element == null || element.isJsonNull() || !element.isJsonPrimitive() ? "" : element.getAsString();
    }

    private String thumbnail(JsonObject data) {
        String thumbnail = str(data, "thumbnail");
        if (thumbnail.isEmpty()) thumbnail = str(data, "path");
        return thumbnail.isEmpty() ? "" : "http://" + imgDomain + thumbnail;
    }

    private Vod homeVod(JsonObject data) {
        return Vod.create().id(str(data, "jump_id")).name(str(data, "title")).pic(thumbnail(data));
    }

    private Vod vod(JsonObject data) {
        String mask = str(data, "mask");
        if (mask.isEmpty() && data.has("playlist") && data.get("playlist").isJsonObject()) {
            JsonObject playlist = data.getAsJsonObject("playlist");
            mask = str(playlist, "title");
            if (mask.isEmpty()) mask = str(playlist, "name");
        }
        return Vod.create().id(str(data, "id")).name(str(data, "title")).pic(thumbnail(data)).remarks(mask);
    }

    private String getValues(JsonObject data, String key, boolean link) {
        if (!data.has(key) || !data.get(key).isJsonArray()) return "";
        StringBuilder sb = new StringBuilder();
        for (JsonElement element : data.getAsJsonArray(key)) {
            JsonObject value = element.getAsJsonObject();
            String title = str(value, "title");
            if (title.isEmpty()) title = str(value, "name");
            sb.append(link ? String.format("[a=cr:{\"id\":\"%s\",\"name\":\"%s\"}/]%s[/a]", title + "/{pg}", title, title) : title).append(" ");
        }
        return Util.substring(sb.toString());
    }

    private String getVodFrom(JsonObject data) {
        List<String> items = new ArrayList<>();
        for (JsonElement source : array(data, "source_list_source")) items.add(str(source.getAsJsonObject(), "name"));
        return String.join("$$$", items);
    }

    private String getVodUrl(JsonObject data) {
        List<String> items = new ArrayList<>();
        for (JsonElement source : array(data, "source_list_source")) {
            List<String> urls = new ArrayList<>();
            for (JsonElement item : array(source.getAsJsonObject(), "source_list")) {
                JsonObject object = item.getAsJsonObject();
                urls.add(str(object, "source_name") + "$" + str(object, "url").replaceAll("ftp", "tvbox-xg:ftp"));
            }
            items.add(String.join("#", urls));
        }
        return String.join("$$$", items);
    }

    // 老版 filters 是 ext 指向的 JSON 文件原文透传, 新版 Response.filters 需要 Map, 在此解析转换.
    private Map<String, List<Filter>> parseFilters(String json) {
        Map<String, List<Filter>> filters = new LinkedHashMap<>();
        try {
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            for (Map.Entry<String, JsonElement> entry : root.entrySet()) {
                List<Filter> list = new ArrayList<>();
                for (JsonElement element : entry.getValue().getAsJsonArray()) {
                    JsonObject object = element.getAsJsonObject();
                    List<Value> values = new ArrayList<>();
                    if (object.has("value")) for (JsonElement value : object.getAsJsonArray("value")) {
                        JsonObject item = value.getAsJsonObject();
                        values.add(Value.create().n(str(item, "n")).v(str(item, "v")));
                    }
                    Filter filter = Filter.create().key(str(object, "key")).name(str(object, "name")).value(values);
                    if (object.has("init")) filter.init(str(object, "init"));
                    list.add(filter);
                }
                filters.put(entry.getKey(), list);
            }
        } catch (Exception ignored) {
        }
        return filters;
    }
}
