package com.github.catvod.spider;

import android.content.Context;

import com.github.catvod.bean.Class;
import com.github.catvod.bean.Result;
import com.github.catvod.bean.Vod;
import com.github.catvod.crawler.Spider;
import com.github.catvod.net.OkHttp;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/**
 * 18av（老版），api: csp_Av18。由 drpy 18av[密] 移植。
 * 老版 API（CatVodSpider-my）。ext 可选：{"host":"新域名","cookie":"..."} 或 host 字符串。
 */
public class Av18 extends Spider {

    protected static final String UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36";

    protected String host = "https://18av.mm-cg.com";
    protected String cookie = "";

    @Override
    public void init(Context context, String extend) throws Exception {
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
        List<Class> classes = new ArrayList<>();
        classes.add(new Class("1", "中文字幕"));
        return Result.string(classes, new ArrayList<>());
    }

    @Override
    public String homeVideoContent() throws Exception {
        return categoryContent("1", "1", false, new HashMap<>());
    }

    @Override
    public String categoryContent(String tid, String pg, boolean filter, HashMap<String, String> extend) throws Exception {
        return page(host + "/zh/chinese_list/all/" + pg + ".html", pg);
    }

    @Override
    public String searchContent(String key, boolean quick, String pg) throws Exception {
        return page(host + "/zh/dt_search/all/" + URLEncoder.encode(key, "UTF-8") + "/" + pg + ".html", pg);
    }

    private String page(String url, String pg) {
        Document doc = Jsoup.parse(fetch(url), host);
        List<Vod> list = new ArrayList<>();
        for (Element item : doc.select(".post")) {
            String href = attr(item, "h3 a, a", "href");
            String title = text(item, "h3 a, h3");
            if (href.isEmpty() || title.isEmpty()) continue;
            String pic = attr(item, "img", "src");
            if (pic.isEmpty()) pic = attr(item, "img", "data-src");
            list.add(new Vod(abs(href), clean(title), abs(pic), text(item, ".meta")));
        }
        return Result.string(Integer.parseInt(pg), 999, 20, 999 * 20, list);
    }

    @Override
    public String detailContent(List<String> ids) throws Exception {
        return sniffDetail(ids.get(0), "18av");
    }

    @Override
    public String playerContent(String flag, String id, List<String> vipFlags) throws Exception {
        return sniffPlay(id);
    }

    protected HashMap<String, String> headers() {
        HashMap<String, String> headers = new HashMap<>();
        headers.put("User-Agent", UA);
        headers.put("Referer", host + "/");
        headers.put("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8");
        if (!cookie.isEmpty()) headers.put("Cookie", cookie);
        return headers;
    }

    protected String fetch(String url) {
        String html = OkHttp.string(url, headers());
        if (html == null || html.isEmpty())
            throw new IllegalStateException("请求失败：" + url + "（域名可能已轮换，请在 ext.host 换新域名）");
        return html;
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

    protected String sniffDetail(String id, String name) {
        String url = abs(id);
        String title = name, pic = "";
        try {
            Document doc = Jsoup.parse(fetch(url), host);
            String t = text(doc, "h1, title");
            if (!t.isEmpty()) title = t;
            pic = meta(doc, "og:image");
        } catch (Exception ignored) {}
        Vod vod = new Vod();
        vod.setVodId(id);
        vod.setVodName(clean(title));
        vod.setVodPic(abs(pic));
        vod.setVodPlayFrom("在线");
        vod.setVodPlayUrl("播放$" + url);
        return Result.string(vod);
    }

    protected String sniffPlay(String id) {
        return Result.get().parse().url(abs(id)).header(headers()).string();
    }
}
