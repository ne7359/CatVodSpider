package com.github.catvod.spider;

import android.content.Context;

import com.github.catvod.bean.Class;
import com.github.catvod.bean.Vod;
import com.github.catvod.crawler.Spider;
import com.github.catvod.utils.Response;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 18av 爬虫（安卓 TV / CatVodSpider），配置对应 "api": "csp_Av18"。
 * 由 drpy 规则 18av[密] 解密后移植：单分类、列表 .post、详情嗅探播放。
 * ext 可选：{"host": "新域名", "cookie": "..."} 或直接传 host 字符串。
 * 这类站点域名经常轮换，失效时改 ext.host 即可，不用重新打包。
 */
public class Av18 extends Spider {

    private static final String UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36";

    protected String host = "https://18av.mm-cg.com";
    protected String cookie = "";

    @Override
    public void init(Context context, String extend) {
        if (extend == null || extend.trim().isEmpty()) return;
        String ext = extend.trim();
        if (ext.startsWith("{")) {
            JsonObject obj = JsonParser.parseString(ext).getAsJsonObject();
            if (obj.has("host")) host = trimSlash(obj.get("host").getAsString());
            if (obj.has("cookie")) cookie = obj.get("cookie").getAsString();
        } else {
            host = trimSlash(ext);
        }
    }

    private static String trimSlash(String s) {
        return s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
    }

    @Override
    public String homeContent(boolean filter) throws Exception {
        return Response.create().classes(List.of(
                Class.create().id("1").name("中文字幕"))).string();
    }

    @Override
    public String homeVideoContent() throws Exception {
        return categoryContent("1", "1", false, new HashMap<>());
    }

    @Override
    public String categoryContent(String tid, String pg, boolean filter,
                                  HashMap<String, String> extend) throws Exception {
        return page(host + "/zh/chinese_list/all/" + pg + ".html", pg);
    }

    @Override
    public String searchContent(String key, boolean quick, String pg) throws Exception {
        String url = host + "/zh/dt_search/all/"
                + URLEncoder.encode(key, StandardCharsets.UTF_8.name()) + "/" + pg + ".html";
        return page(url, pg);
    }

    private String page(String url, String pg) throws Exception {
        Document doc = Jsoup.parse(fetch(url), host);
        List<Vod> vods = new ArrayList<>();
        for (Element item : doc.select(".post")) {
            String href = attr(item, "h3 a, a", "href");
            String title = text(item, "h3 a, h3");
            if (href.isEmpty() || title.isEmpty()) continue;
            String pic = attr(item, "img", "src");
            if (pic.isEmpty()) pic = attr(item, "img", "data-src");
            vods.add(Vod.create().id(abs(href)).name(clean(title))
                    .pic(abs(pic)).remarks(text(item, ".meta")));
        }
        return Response.create().vods(vods)
                .page(Integer.parseInt(pg), 999, 20, 999 * 20).string();
    }

    @Override
    public String detailContent(List<String> ids) throws Exception {
        return sniffDetail(ids.get(0), "18av");
    }

    @Override
    public String playerContent(String flag, String id, List<String> vipFlags) throws Exception {
        return sniffPlay(id);
    }

    protected String fetch(String url) throws Exception { return fetch(url, null); }

    protected String fetch(String url, JsonObject extra) throws Exception {
        JsonObject headers = new JsonObject();
        headers.addProperty("User-Agent", UA);
        headers.addProperty("Referer", host + "/");
        headers.addProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8");
        if (!cookie.isEmpty()) headers.addProperty("Cookie", cookie);
        JsonObject options = new JsonObject();
        options.add("headers", headers);
        options.addProperty("timeout", 20000);
        if (extra != null) for (Map.Entry<String, com.google.gson.JsonElement> e : extra.entrySet()) options.add(e.getKey(), e.getValue());
        String result = net.req(url, options.toString());
        JsonObject resp = JsonParser.parseString(result).getAsJsonObject();
        if (resp.has("error") && !resp.get("error").isJsonNull())
            throw new IllegalStateException(resp.get("error").getAsString());
        int code = resp.has("code") ? resp.get("code").getAsInt() : 0;
        String content = resp.has("content") ? resp.get("content").getAsString() : "";
        if (code < 200 || code >= 400) throw new IllegalStateException("HTTP " + code + "：" + url + "（域名可能已轮换，请在 ext.host 换新域名）");
        return content;
    }

    protected String abs(String url) {
        if (url == null || url.isEmpty()) return "";
        if (url.startsWith("http")) return url;
        if (url.startsWith("//")) return "https:" + url;
        return host + (url.startsWith("/") ? url : "/" + url);
    }

    protected static String clean(String s) {
        return s == null ? "" : s.replace('$', ' ').replace('#', ' ').trim();
    }

    protected static String text(Element root, String selector) {
        Element el = root.selectFirst(selector);
        return el == null ? "" : el.text().trim();
    }

    protected static String attr(Element root, String selector, String name) {
        Element el = root.selectFirst(selector);
        return el == null ? "" : el.attr(name).trim();
    }

    protected static String meta(Document doc, String property) {
        Element el = doc.selectFirst("meta[property=" + property + "]");
        return el == null ? "" : el.attr("content").trim();
    }

    protected String sniffDetail(String id, String name) throws Exception {
        String url = abs(id);
        String title = name, pic = "";
        try {
            Document doc = Jsoup.parse(fetch(url), host);
            String t = text(doc, "h1, title");
            if (!t.isEmpty()) title = t;
            pic = meta(doc, "og:image");
        } catch (Exception ignored) {}
        Vod vod = Vod.create().id(id).name(clean(title)).pic(abs(pic))
                .playFrom("在线").playUrl("播放$" + url);
        return Response.create().vod(vod).string();
    }

    protected String sniffPlay(String id) throws Exception {
        return Response.create().parse().url(abs(id))
                .header(Map.of("User-Agent", UA, "Referer", host + "/")).string();
    }
}
