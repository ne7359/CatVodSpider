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
import org.jsoup.select.Elements;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * cn.pornhub.com 爬虫（安卓 TV / CatVodSpider）。
 *
 * 放到 app/src/main/java/com/github/catvod/spider/PornHub.java，
 * 配置里对应 "api": "csp_PornHub"。
 *
 * ext 可选（对象或字符串）：
 *   {"host": "https://cn.pornhub.com", "cookie": "age_verified=1; ...", "ua": "..."}
 *   字符串时视为 host。host 可换成 www.pornhub.com 等镜像域名。
 *
 * 说明：列表页用多套 CSS 选择器兜底解析，详情页从页面内嵌的
 * mediaDefinitions 里提取各清晰度直链；提取不到时回退为 parse=1 嗅探。
 * 站点有年龄确认与地区限制，默认带 age_verified Cookie；
 * 若返回验证页，把浏览器里通过验证后的 Cookie 填到 ext.cookie。
 */
public class PornHub extends Spider {

    private static final String DEFAULT_HOST = "https://cn.pornhub.com";
    private static final String DEFAULT_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36";
    private static final String DEFAULT_COOKIE =
            "age_verified=1; accessAgeDisclaimerPH=1; accessAgeDisclaimerUK=1; cookieConsent=3";

    private static final Pattern VIEWKEY = Pattern.compile("viewkey=([A-Za-z0-9]+)");
    // mediaDefinitions 里每条大致为 {"format":"mp4","quality":"720","videoUrl":"https:\/\/..."}
    private static final Pattern MEDIA = Pattern.compile(
            "\"quality\"\\s*:\\s*\"?(\\d+)\"?[^}]*?\"videoUrl\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern MEDIA_REVERSE = Pattern.compile(
            "\"videoUrl\"\\s*:\\s*\"([^\"]+)\"[^}]*?\"quality\"\\s*:\\s*\"?(\\d+)\"?");
    private static final Pattern M3U8 = Pattern.compile("https:[^\"'\\\\ ]+\\.m3u8[^\"'\\\\ ]*");

    private String host = DEFAULT_HOST;
    private String cookie = DEFAULT_COOKIE;
    private String ua = DEFAULT_UA;

    @Override
    public void init(Context context, String extend) {
        if (extend == null || extend.trim().isEmpty()) return;
        String ext = extend.trim();
        if (ext.startsWith("{")) {
            JsonObject obj = JsonParser.parseString(ext).getAsJsonObject();
            if (obj.has("host")) host = trimSlash(obj.get("host").getAsString());
            if (obj.has("cookie")) cookie = obj.get("cookie").getAsString();
            if (obj.has("ua")) ua = obj.get("ua").getAsString();
        } else {
            host = trimSlash(ext);
        }
    }

    @Override
    public String homeContent(boolean filter) throws Exception {
        List<Class> classes = new ArrayList<>();
        classes.add(Class.create().id("mr").name("最新"));
        classes.add(Class.create().id("ht").name("最热门"));
        classes.add(Class.create().id("tr").name("评分最高"));
        classes.add(Class.create().id("mv").name("观看最多"));
        classes.add(Class.create().id("lg").name("最长"));
        return Response.create().classes(classes).string();
    }

    @Override
    public String homeVideoContent() throws Exception {
        return categoryContent("ht", "1", false, new HashMap<>());
    }

    @Override
    public String categoryContent(String tid, String pg, boolean filter,
                                  HashMap<String, String> extend) throws Exception {
        String url = host + "/video?o=" + tid + "&page=" + pg;
        return Response.create().vods(parseList(fetch(url)))
                .page(Integer.parseInt(pg), 999, 32, 999 * 32).string();
    }

    @Override
    public String searchContent(String key, boolean quick, String pg) throws Exception {
        String url = host + "/video/search?search="
                + URLEncoder.encode(key, StandardCharsets.UTF_8.name()) + "&page=" + pg;
        return Response.create().vods(parseList(fetch(url)))
                .page(Integer.parseInt(pg), 999, 32, 999 * 32).string();
    }

    @Override
    public String detailContent(List<String> ids) throws Exception {
        String viewkey = ids.get(0);
        String html = fetch(detailUrl(viewkey));
        Document doc = Jsoup.parse(html, host);

        String title = text(doc, "h1.title, h1");
        if (title.isEmpty()) title = meta(doc, "og:title");
        String pic = meta(doc, "og:image");
        String desc = meta(doc, "og:description");

        Map<String, String> qualities = parseQualities(html);
        StringBuilder playUrl = new StringBuilder();
        if (qualities.isEmpty()) {
            // 没提取到直链：给网页地址走嗅探
            playUrl.append("嗅探$").append(viewkey);
        } else {
            for (String quality : qualities.keySet()) {
                if (playUrl.length() > 0) playUrl.append('#');
                // 播放值写成 viewkey@清晰度，播放时据此重新取直链（直链带签名会过期，不直接存）
                String label = quality.equals("HLS") ? "HLS" : quality + "p";
                playUrl.append(label).append('$').append(viewkey).append('@').append(quality);
            }
        }

        Vod vod = Vod.create()
                .id(viewkey)
                .name(title.isEmpty() ? viewkey : clean(title))
                .pic(pic)
                .content(desc)
                .playFrom("PornHub")
                .playUrl(playUrl.toString());
        return Response.create().vod(vod).string();
    }

    @Override
    public String playerContent(String flag, String id, List<String> vipFlags) throws Exception {
        // id 为详情里约定的 viewkey@清晰度；嗅探时只有 viewkey
        String viewkey = id;
        String quality = "";
        int at = id.indexOf('@');
        if (at > 0) {
            viewkey = id.substring(0, at);
            quality = id.substring(at + 1);
        }

        Map<String, String> qualities = parseQualities(fetch(detailUrl(viewkey)));
        String url = qualities.get(quality);
        if (url == null && !qualities.isEmpty()) {
            url = qualities.values().iterator().next(); // 最高清晰度
        }
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("User-Agent", ua);
        headers.put("Referer", detailUrl(viewkey));
        if (url == null) {
            return Response.create().parse().url(detailUrl(viewkey)).header(headers).string();
        }
        return Response.create().url(url).header(headers).string();
    }

    // ---------- 解析 ----------

    private List<Vod> parseList(String html) {
        Document doc = Jsoup.parse(html, host);
        Elements items = doc.select(
                "li.pcVideoListItem, div.pcVideoListItem, li.videoblock, div.videoblock, li.videoBox");
        List<Vod> vods = new ArrayList<>();
        Map<String, Boolean> seen = new HashMap<>();
        for (Element item : items) {
            Element link = item.selectFirst("a[href*=view_video.php]");
            if (link == null) continue;
            Matcher m = VIEWKEY.matcher(link.attr("href"));
            if (!m.find()) continue;
            String viewkey = m.group(1);
            if (seen.put(viewkey, Boolean.TRUE) != null) continue;

            String title = link.attr("title");
            if (title.isEmpty()) title = text(item, ".title a, .title, span.title");
            if (title.isEmpty()) {
                Element img = item.selectFirst("img");
                if (img != null) title = img.attr("alt");
            }

            String pic = "";
            Element img = item.selectFirst("img");
            if (img != null) {
                for (String attr : new String[]{"data-thumb_url", "data-src", "data-mediabook", "src"}) {
                    String v = img.attr(attr);
                    if (!v.isEmpty() && !v.startsWith("data:")) { pic = v; break; }
                }
            }

            String remarks = text(item, ".duration, var.duration");
            String views = text(item, ".views var, .views");
            if (!views.isEmpty()) remarks = remarks.isEmpty() ? views : remarks + " · " + views;

            vods.add(Vod.create()
                    .id(viewkey)
                    .name(clean(title.isEmpty() ? viewkey : title))
                    .pic(pic)
                    .remarks(remarks));
        }
        return vods;
    }

    /** 返回 清晰度 -> 直链，按清晰度从高到低排序。 */
    private Map<String, String> parseQualities(String html) {
        Map<String, String> map = new LinkedHashMap<>();
        Matcher m = MEDIA.matcher(html);
        while (m.find()) map.put(m.group(1), unescape(m.group(2)));
        if (map.isEmpty()) {
            m = MEDIA_REVERSE.matcher(html);
            while (m.find()) map.put(m.group(2), unescape(m.group(1)));
        }
        if (map.isEmpty()) {
            m = M3U8.matcher(html.replace("\\/", "/"));
            if (m.find()) map.put("HLS", m.group());
        }
        List<Map.Entry<String, String>> entries = new ArrayList<>(map.entrySet());
        entries.sort(Comparator.comparingInt(
                (Map.Entry<String, String> e) -> parseInt(e.getKey())).reversed());
        Map<String, String> sorted = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : entries) sorted.put(e.getKey(), e.getValue());
        return sorted;
    }

    // ---------- 工具 ----------

    private String fetch(String url) throws Exception {
        JsonObject headers = new JsonObject();
        headers.addProperty("User-Agent", ua);
        headers.addProperty("Referer", host + "/");
        headers.addProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8");
        if (!cookie.isEmpty()) headers.addProperty("Cookie", cookie);
        JsonObject options = new JsonObject();
        options.add("headers", headers);
        options.addProperty("timeout", 20000);
        String result = net.req(url, options.toString());
        JsonObject resp = JsonParser.parseString(result).getAsJsonObject();
        if (resp.has("error") && !resp.get("error").isJsonNull()) {
            throw new IllegalStateException(resp.get("error").getAsString());
        }
        int code = resp.has("code") ? resp.get("code").getAsInt() : 0;
        String content = resp.has("content") ? resp.get("content").getAsString() : "";
        if (code == 403 || content.contains("age-verification") || content.contains("Age Verification")) {
            throw new IllegalStateException(
                    "站点返回年龄验证/地区限制（HTTP " + code + "），请在 ext.cookie 填入浏览器通过验证后的 Cookie，或更换 ext.host 镜像域名");
        }
        if (code < 200 || code >= 400) throw new IllegalStateException("HTTP " + code + "：" + url);
        return content;
    }

    private String detailUrl(String viewkey) {
        return host + "/view_video.php?viewkey=" + viewkey;
    }

    private static String text(Element root, String selector) {
        Element el = root.selectFirst(selector);
        return el == null ? "" : el.text().trim();
    }

    private static String meta(Document doc, String property) {
        Element el = doc.selectFirst("meta[property=" + property + "]");
        return el == null ? "" : el.attr("content").trim();
    }

    private static String unescape(String url) {
        return url.replace("\\/", "/").replace("\\u0026", "&");
    }

    private static String clean(String s) {
        return s.replace('$', ' ').replace('#', ' ').trim();
    }

    private static String trimSlash(String s) {
        return s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
    }

    private static int parseInt(String s) {
        try { return Integer.parseInt(s); } catch (NumberFormatException e) { return 0; }
    }
}
