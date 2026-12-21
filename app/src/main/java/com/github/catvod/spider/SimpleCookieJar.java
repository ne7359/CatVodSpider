package com.github.catvod.spider;

import com.github.catvod.crawler.SpiderDebug;
import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import okhttp3.HttpUrl;

/**
 * 移植说明: 老版 com.github.catvod.api.SimpleCookieJar 迁入 spider 包
 * (新仓库打包只含 spider/js 两包); commons-lang3 StringUtils 改类内写法,
 * Json.toJson 改 Gson。逻辑与老版一致。
 */
public class SimpleCookieJar {
    private Map<String, Map<String, String>> cookieStore = new HashMap<>();

    public Map<String, Map<String, String>> getCookieStore() {
        return cookieStore;
    }

    public void setCookieStore(Map<String, Map<String, String>> cookieStore) {
        this.cookieStore = cookieStore;
    }

    public SimpleCookieJar() {
    }

    public void saveFromResponse(String url, List<String> cookies) {
        HttpUrl httpUrl = HttpUrl.parse(url);
        if (httpUrl == null || cookies == null) return;
        SpiderDebug.log(" saveFromResponse url: " + url);
        SpiderDebug.log(" saveFromResponse cookie : " + new Gson().toJson(cookies));
        Map<String, String> oldCookies = cookieStore.get(httpUrl.host()) != null ? cookieStore.get(httpUrl.host()) : new HashMap<>();
        for (String newCookie : cookies) {
            String[] split = newCookie.split(";");
            String cookieItem = split[0].trim();
            int equalsIndex = cookieItem.indexOf('=');
            if (equalsIndex > 0) {
                String key = cookieItem.substring(0, equalsIndex);
                String value = equalsIndex < cookieItem.length() - 1 ? cookieItem.substring(equalsIndex + 1) : "";
                // 老版条件 value.equals("SSON") && isAllBlank(value) 恒假, 保留原语义直接存入
                oldCookies.put(key, value);
            }
        }
        cookieStore.put(httpUrl.host(), oldCookies);
        SpiderDebug.log(" cookieStore now: " + new Gson().toJson(cookieStore));
    }

    public void setGlobalCookie(JsonObject jsonObject) {
        for (Map.Entry<String, JsonElement> entry : jsonObject.entrySet()) {
            // ext 里可能混有 username/password 等字符串字段, 只处理 host->cookie 对象
            if (!entry.getValue().isJsonObject()) continue;
            String key = entry.getKey();
            JsonObject value = entry.getValue().getAsJsonObject();
            Map<String, String> cookiesForHost = new HashMap<>();
            for (String k : value.keySet()) {
                cookiesForHost.put(k, value.get(k).getAsString());
            }
            cookieStore.put(key, cookiesForHost);
        }
    }

    /**
     * 根据请求URl获取cookie
     */
    public String loadForRequest(String url) {
        HttpUrl httpUrl = HttpUrl.parse(url);
        Map<String, String> cookieMap = httpUrl == null ? null : cookieStore.get(httpUrl.host());
        List<String> cookieList = new ArrayList<>();
        if (cookieMap != null && !cookieMap.isEmpty()) {
            for (String s : cookieMap.keySet()) {
                cookieList.add(s + "=" + cookieMap.get(s));
            }
        }
        String cookie = String.join(";", cookieList);
        SpiderDebug.log(" loadForRequest url:" + url);
        SpiderDebug.log(" loadForRequest cookie:" + cookie);
        return cookie;
    }
}
