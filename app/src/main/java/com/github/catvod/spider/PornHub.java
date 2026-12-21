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
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/**
 * PornHub（老版），api: csp_PornHub。详情 mediaDefinitions 取多清晰度直链。
 * 老版 API（CatVodSpider-my）。ext 可选：{"host":"新域名","cookie":"..."} 或 host 字符串。
 */
public class PornHub extends Spider {

    protected static final String UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36";

    protected String host = "https://cn.pornhub.com";
    protected String cookie = "";

    @Override
    public void init(Context context, String extend) throws Exception {
        super.init(context, extend);
        if (extend != null && !extend.trim().isEmpty()) {
            String ext = extend.trim();
            if (ext.startsWith("{")) {
                JsonObject obj = JsonParser.parseString(ext).getAsJsonObject();
                if (obj.has("host")) host = trimSlash(obj.get("host").getAsString());
                if (obj.has("cookie")) cookie = obj.get("cookie").getAsString();
            } else {
                host = trimSlash(ext);
            }
        }
        if (cookie.isEmpty()) cookie = "age_verified=1; accessAgeDisclaimerPH=1; accessAgeDisclaimerUK=1";
    }

    private static String trimSlash(String s) {
        return s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
    }

    private static final Pattern MEDIA = Pattern.compile(
            "\"quality\"\\s*:\\s*\"?(\\d+)\"?" + "[^}]*?\"videoUrl\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern MEDIA2 = Pattern.compile(
            "\"videoUrl\"\\s*:\\s*\"([^\"]+)\"[^}]*?\"quality\"\\s*:\\s*\"?(\\d+)");

    @Override
    public String homeContent(boolean filter) throws Exception {
        List<Class> classes = new ArrayList<>();
        classes.add(new Class("mr", "最新"));
        classes.add(new Class("ht", "最热门"));
        classes.add(new Class("tr", "评分最高"));
        classes.add(new Class("mv", "观看最多"));
        classes.add(new Class("lg", "最长"));
        return Result.string(classes, new ArrayList<>());
    }

    @Override
    public String homeVideoContent() throws Exception {
        return categoryContent("mr", "1", false, new HashMap<>());
    }

    @Override
    public String categoryContent(String tid, String pg, boolean filter, HashMap<String, String> extend) throws Exception {
        return page(host + "/video?o=" + tid + "&page=" + pg, pg);
    }

    @Override
    public String searchContent(String key, boolean quick, String pg) throws Exception {
        return page(host + "/video/search?search=" + URLEncoder.encode(key, "UTF-8") + "&page=" + pg, pg);
    }

    private String page(String url, String pg) {
        Document doc = Jsoup.parse(fetch(url), host);
        List<Vod> list = new ArrayList<>();
        for (Element item : doc.select("li.pcVideoListItem, div.pcVideoListItem, li.videoblock, div.videoblock, li.videoBox")) {
            String href = attr(item, "a", "href");
            String title = attr(item, "a", "title");
            if (title.isEmpty()) title = text(item, ".title, .videoTitle");
            if (href.isEmpty() || title.isEmpty()) continue;
            String pic = attr(item, "img", "data-thumb_url");
            if (pic.isEmpty()) pic = attr(item, "img", "data-src");
            if (pic.isEmpty()) pic = attr(item, "img", "src");
            String remarks = text(item, ".duration");
            list.add(new Vod(abs(href), clean(title), abs(pic), remarks));
        }
        return Result.string(Integer.parseInt(pg), 999, 20, 999 * 20, list);
    }

    private Map<String, String> qualities(String html) {
        Map<String, String> map = new LinkedHashMap<>();
        Matcher m = MEDIA.matcher(html);
        while (m.find()) map.put(m.group(1), m.group(2).replace("\\/", "/"));
        m = MEDIA2.matcher(html);
        while (m.find()) map.put(m.group(2), m.group(1).replace("\\/", "/"));
        return map;
    }

    @Override
    public String detailContent(List<String> ids) throws Exception {
        String url = abs(ids.get(0));
        String html = fetch(url);
        Document doc = Jsoup.parse(html, host);
        String title = text(doc, "h1.title, h1");
        if (title.isEmpty()) title = meta(doc, "og:title");
        Map<String, String> map = qualities(html);
        StringBuilder playUrl = new StringBuilder();
        if (map.isEmpty()) {
            playUrl.append("嗅探$").append(url);
        } else {
            List<String> keys = new ArrayList<>(map.keySet());
            keys.sort((a, b) -> Integer.compare(Integer.parseInt(b), Integer.parseInt(a)));
            for (String q : keys) {
                if (playUrl.length() > 0) playUrl.append('#');
                playUrl.append(q).append("p$").append(url).append('@').append(q);
            }
        }
        Vod vod = new Vod();
        vod.setVodId(url);
        vod.setVodName(clean(title.isEmpty() ? "PornHub" : title));
        vod.setVodPic(abs(meta(doc, "og:image")));
        vod.setVodContent(meta(doc, "og:description"));
        vod.setVodPlayFrom("PornHub");
        vod.setVodPlayUrl(playUrl.toString());
        return Result.string(vod);
    }

    @Override
    public String playerContent(String flag, String id, List<String> vipFlags) throws Exception {
        String url = id, quality = "";
        int at = id.lastIndexOf('@');
        if (at > 0) { url = id.substring(0, at); quality = id.substring(at + 1); }
        try {
            Map<String, String> map = qualities(fetch(abs(url)));
            String direct = map.get(quality);
            if (direct == null && !map.isEmpty()) {
                List<String> keys = new ArrayList<>(map.keySet());
                keys.sort((a, b) -> Integer.compare(Integer.parseInt(b), Integer.parseInt(a)));
                direct = map.get(keys.get(0));
            }
            if (direct != null && direct.startsWith("http"))
                return Result.get().url(direct).header(headers()).string();
        } catch (Exception ignored) {}
        return sniffPlay(url);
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
