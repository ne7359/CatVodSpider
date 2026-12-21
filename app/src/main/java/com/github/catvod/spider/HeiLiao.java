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
import android.util.Base64;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;

import java.io.ByteArrayInputStream;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/**
 * 黑料不打烊（老版），api: csp_HeiLiao。封面 AES 解密走 Proxy ?do=heiliao。
 * 老版 API（CatVodSpider-my）。ext 可选：{"host":"新域名","cookie":"..."} 或 host 字符串。
 */
public class HeiLiao extends Spider {

    protected static final String UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36";

    protected String host = "https://laowd.pgvuuxn.cc";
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
        try {
            Document doc = Jsoup.parse(fetch(host), host);
            for (Element a : doc.select(".slider-content a")) {
                String name = a.text().trim();
                String href = a.attr("href").trim();
                if (!name.isEmpty() && !href.isEmpty()) classes.add(new Class(href, name));
            }
        } catch (Exception ignored) {}
        if (classes.isEmpty()) classes.add(new Class("/", "最新"));
        return Result.string(classes, new ArrayList<>());
    }

    @Override
    public String homeVideoContent() throws Exception {
        return categoryContent("/", "1", false, new HashMap<>());
    }

    @Override
    public String categoryContent(String tid, String pg, boolean filter, HashMap<String, String> extend) throws Exception {
        String path = tid == null || tid.isEmpty() || "/".equals(tid) ? "" : tid;
        if (!path.isEmpty() && !path.startsWith("/")) path = "/" + path;
        Document doc = Jsoup.parse(fetch(host + path + "/page/" + pg), host);
        List<Vod> list = new ArrayList<>();
        for (Element item : doc.select(".video-item")) {
            String href = attr(item, "a", "href");
            String title = text(item, ".title");
            if (href.isEmpty() || title.isEmpty()) continue;
            Matcher m = Pattern.compile("'([^']+)'").matcher(attr(item, "img", "onload"));
            String pic = m.find() ? m.group(1) : attr(item, "img", "src");
            if (pic.contains(".gif")) continue;
            String picUrl = pic.isEmpty() ? "" : Proxy.getUrl() + "?do=heiliao&url=" + URLEncoder.encode(abs(pic), "UTF-8");
            list.add(new Vod(abs(href), clean(title), picUrl));
        }
        return Result.string(Integer.parseInt(pg), 999, 20, 999 * 20, list);
    }

    @Override
    public String searchContent(String key, boolean quick, String pg) throws Exception {
        HashMap<String, String> params = new HashMap<>();
        params.put("word", key);
        params.put("page", pg);
        String body = OkHttp.post(host + "/index/search_article", params, headers()).getBody();
        List<Vod> list = new ArrayList<>();
        JsonObject root = JsonParser.parseString(body).getAsJsonObject();
        JsonArray array = root.has("data") && root.getAsJsonObject("data").has("list")
                ? root.getAsJsonObject("data").getAsJsonArray("list") : new JsonArray();
        for (JsonElement el : array) {
            JsonObject item = el.getAsJsonObject();
            String id = item.has("id") ? item.get("id").getAsString() : "";
            String title = item.has("title") ? item.get("title").getAsString() : "";
            String thumb = item.has("thumb") ? item.get("thumb").getAsString() : "";
            String date = item.has("created_date") ? item.get("created_date").getAsString() : "";
            if (id.isEmpty() || title.isEmpty()) continue;
            String picUrl = thumb.isEmpty() ? "" : Proxy.getUrl() + "?do=heiliao&url=" + URLEncoder.encode(abs(thumb), "UTF-8");
            list.add(new Vod(host + "/archives/" + id + ".html", clean(title), picUrl, date));
        }
        return Result.string(Integer.parseInt(pg), 999, 20, 999 * 20, list);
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
        Vod vod = new Vod();
        vod.setVodId(url);
        vod.setVodName(clean(title.isEmpty() ? "黑料不打烊" : title));
        vod.setVodPlayFrom("在线");
        vod.setVodPlayUrl("播放$" + (playUrl.isEmpty() ? url : playUrl));
        return Result.string(vod);
    }

    @Override
    public String playerContent(String flag, String id, List<String> vipFlags) throws Exception {
        if (id.contains(".m3u8") || id.contains(".mp4"))
            return Result.get().url(id).header(headers()).string();
        return sniffPlay(id);
    }

    /** 封面图 AES-CBC 解密，由 Proxy 的 do=heiliao 调用。 */
    public static Object[] proxy(Map<String, String> params) throws Exception {
        String url = params.get("url");
        if (url == null || url.isEmpty())
            return new Object[]{404, "text/plain; charset=utf-8", new ByteArrayInputStream(new byte[0])};
        HashMap<String, String> headers = new HashMap<>();
        headers.put("User-Agent", UA);
        String b64 = OkHttp.string(url, headers);
        byte[] encrypted = Base64.decode(b64.trim(), Base64.DEFAULT);
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cipher.init(Cipher.DECRYPT_MODE,
                new SecretKeySpec("f5d965df75336270".getBytes("UTF-8"), "AES"),
                new IvParameterSpec("97b60394abc2fbe1".getBytes("UTF-8")));
        byte[] image = cipher.doFinal(encrypted);
        String type = url.contains(".png") ? "image/png" : "image/jpeg";
        return new Object[]{200, type, new ByteArrayInputStream(image)};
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
