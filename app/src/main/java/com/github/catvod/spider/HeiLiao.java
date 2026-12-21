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
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;

import java.io.ByteArrayInputStream;
import java.util.Base64;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 黑料不打烊爬虫（安卓 TV / CatVodSpider），配置对应 "api": "csp_HeiLiao"。
 * 由 drpy 规则 黑料不打烊[密] 解密后移植：分类从首页 .slider-content 动态读取，
 * 列表 .video-item，详情 .dplayer config 取直链，封面图 AES 加密走本地 proxy 解密。
 * ext 可选：{"host": "新域名", "cookie": "..."} 或直接传 host 字符串。
 * 这类站点域名经常轮换，失效时改 ext.host 即可，不用重新打包。
 */
public class HeiLiao extends Spider {

    private static final String UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36";

    protected String host = "https://laowd.bywictrj.cc";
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
        List<Class> classes = new ArrayList<>();
        try {
            Document doc = Jsoup.parse(fetch(host), host);
            for (Element a : doc.select(".slider-content a")) {
                String name = a.text().trim();
                String href = a.attr("href").trim();
                if (!name.isEmpty() && !href.isEmpty())
                    classes.add(Class.create().id(href).name(name));
            }
        } catch (Exception ignored) {}
        if (classes.isEmpty()) classes.add(Class.create().id("/").name("最新"));
        return Response.create().classes(classes).string();
    }

    @Override
    public String homeVideoContent() throws Exception {
        return categoryContent("/", "1", false, new HashMap<>());
    }

    @Override
    public String categoryContent(String tid, String pg, boolean filter,
                                  HashMap<String, String> extend) throws Exception {
        String path = tid == null || tid.isEmpty() || "/".equals(tid) ? "" : tid;
        if (!path.isEmpty() && !path.startsWith("/")) path = "/" + path;
        String url = host + path + "/page/" + pg + "/";
        Document doc = Jsoup.parse(fetch(url), host);
        List<Vod> vods = new ArrayList<>();
        for (Element item : doc.select(".video-item")) {
            String href = attr(item, "a", "href");
            String title = text(item, ".title");
            if (href.isEmpty() || title.isEmpty()) continue;
            String onload = attr(item, "img", "onload");
            Matcher m = Pattern.compile("'([^']+)'").matcher(onload);
            String pic = m.find() ? m.group(1) : attr(item, "img", "src");
            if (pic.contains(".gif")) continue;
            String picUrl = pic.isEmpty() ? "" : proxyUrl(Map.of("url", abs(pic)));
            vods.add(Vod.create().id(abs(href)).name(clean(title)).pic(picUrl));
        }
        return Response.create().vods(vods)
                .page(Integer.parseInt(pg), 999, 20, 999 * 20).string();
    }

    @Override
    public String searchContent(String key, boolean quick, String pg) throws Exception {
        JsonObject extra = new JsonObject();
        extra.addProperty("method", "POST");
        extra.addProperty("postType", "form");
        JsonObject data = new JsonObject();
        data.addProperty("word", key);
        data.addProperty("page", pg);
        extra.add("data", data);
        String body = fetch(host + "/index/search_article", extra);
        List<Vod> vods = new ArrayList<>();
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        JsonArray list = root.has("data") && root.getAsJsonObject("data").has("list")
                ? root.getAsJsonObject("data").getAsJsonArray("list") : new JsonArray();
        for (JsonElement el : list) {
            JsonObject item = el.getAsJsonObject();
            String id = item.has("id") ? item.get("id").getAsString() : "";
            String title = item.has("title") ? item.get("title").getAsString() : "";
            String thumb = item.has("thumb") ? item.get("thumb").getAsString() : "";
            String date = item.has("created_date") ? item.get("created_date").getAsString() : "";
            if (id.isEmpty() || title.isEmpty()) continue;
            vods.add(Vod.create().id(host + "/archives/" + id + ".html")
                    .name(clean(title)).remarks(date)
                    .pic(thumb.isEmpty() ? "" : proxyUrl(Map.of("url", abs(thumb)))));
        }
        return Response.create().vods(vods)
                .page(Integer.parseInt(pg), 999, 20, 999 * 20).string();
    }

    @Override
    public String detailContent(List<String> ids) throws Exception {
        String url = abs(ids.get(0));
        Document doc = Jsoup.parse(fetch(url), host);
        String title = text(doc, "title");
        String playUrl = "";
        Element player = doc.selectFirst(".dplayer");
        if (player != null && player.hasAttr("config")) {
            try {
                JsonObject config = JsonParser.parseString(player.attr("config")).getAsJsonObject();
                playUrl = config.getAsJsonObject("video").get("url").getAsString();
            } catch (Exception ignored) {}
        }
        Vod vod = Vod.create().id(url).name(clean(title.isEmpty() ? "黑料不打烊" : title))
                .playFrom("在线")
                .playUrl("播放$" + (playUrl.isEmpty() ? url : playUrl));
        return Response.create().vod(vod).string();
    }

    @Override
    public String playerContent(String flag, String id, List<String> vipFlags) throws Exception {
        if (id.contains(".m3u8") || id.contains(".mp4")) {
            return Response.create().url(id)
                    .header(Map.of("User-Agent", UA, "Referer", host + "/")).string();
        }
        return sniffPlay(id);
    }

    /** 封面图是 AES-CBC 加密的 base64 文本，解密后以图片流返回。 */
    @Override
    public Object[] proxy(Map<String, String> params) throws Exception {
        String url = params.get("url");
        if (url == null || url.isEmpty())
            return new Object[]{404, "text/plain; charset=utf-8", new ByteArrayInputStream(new byte[0])};
        JsonObject extra = new JsonObject();
        extra.addProperty("buffer", 2);
        String b64 = fetch(url, extra);
        byte[] encrypted = Base64.getDecoder().decode(b64.trim());
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cipher.init(Cipher.DECRYPT_MODE,
                new SecretKeySpec("f5d965df75336270".getBytes(StandardCharsets.UTF_8), "AES"),
                new IvParameterSpec("97b60394abc2fbe1".getBytes(StandardCharsets.UTF_8)));
        byte[] image = cipher.doFinal(encrypted);
        String type = url.contains(".png") ? "image/png" : "image/jpeg";
        return new Object[]{200, type, new ByteArrayInputStream(image)};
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
