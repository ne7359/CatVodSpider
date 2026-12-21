package com.github.catvod.spider;

import com.github.catvod.bean.Class;
import com.github.catvod.bean.Vod;
import com.github.catvod.crawler.Spider;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.utils.Crypto;
import com.github.catvod.utils.Json;
import com.github.catvod.utils.Response;
import com.github.catvod.utils.Util;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

import java.net.URI;
import java.nio.charset.Charset;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Glod（原 Glod.kt，老版 API），翻译为 Java 并移植到 FongMi 新版 API：
 * Result->Response、OkHttp.string->net.get、Util.base64Decode/webHeaders/sha1Hex 类内复刻、
 * Util.MD5->Crypto.md5、commons-lang3 日期处理->SimpleDateFormat、
 * 老版 Vod.VodPlayBuilder->直接拼 playFrom/playUrl。
 */
public class Glod extends Spider {

    private final String host = base64Decode("aHR0cHM6Ly93d3cuY2Zrajg2LmNvbS8=");

    private final String epUrl = "/api/mw-movie/anonymous/v1/video/episode/url?id=%s&nid=%s";

    private final String deviceId = UUID.randomUUID().toString();

    private final List<Class> classList = List.of(
            Class.create().id("1").name("电影"),
            Class.create().id("2").name("电视剧"),
            Class.create().id("4").name("动漫"),
            Class.create().id("3").name("综艺"));

    @Override
    public String homeContent(boolean filter) throws Exception {
        String string = net.get(host, webHeaders("https://www.bing.com"));
        List<Vod> vodList = parseFromJson(string, "home");
        return Response.create().classes(classList).vods(vodList).string();
    }

    @Override
    public String detailContent(List<String> ids) throws Exception {
        String url = host + ids.get(0);
        String string = net.get(url, webHeaders(host));
        Document parse = Jsoup.parse(string);
        String name = parse.select("h1.title").text();
        String img = parse.select("div[class^=detail__CardImg] img").attr("src");
        String tag = String.join(" ", parse.select("div.tags > a.tag").eachText());
        Vod vod = Vod.create().id(ids.get(0)).name(name).pic(img).remarks(tag);
        Elements director = parse.select("div.director");
        String d = director.get(0).select("a").text();
        String actor = String.join(" ", director.get(1).select("a").eachText());
        vod.actor(actor);
        vod.director(d);
        String desc = parse.select("div.intro div.wrapper_more_text").text();
        vod.content(desc);

        Elements linkList = parse.select("div.listitem > a");

        StringBuilder playUrl = new StringBuilder();
        for (Element element : linkList) {
            if (playUrl.length() > 0) playUrl.append('#');
            playUrl.append(element.text()).append('$').append(element.attr("href"));
        }

        String time = parse.select("div.item:contains(上映时间)").select(".item-top").text();
        vod.year(new SimpleDateFormat("yyyy", Locale.getDefault())
                .format(new SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).parse(time)));
        vod.playFrom("glod");
        vod.playUrl(playUrl.toString());
        return Response.create().vod(vod).string();
    }

    /**
     * 请求头
     * t 时间戳
     * sign 签名
     * deviceId
     * authorization 空的
     * 还有cookie
     */
    @Override
    public String playerContent(String flag, String id, List<String> vipFlags) throws Exception {
        String[] list = id.split("/");
        String i = list[3];
        String nid = list[5];
        HashMap<String, String> webHeaders = webHeaders(host);
        String time = String.valueOf(new Date().getTime());
        String sign = sha1Hex(
                Crypto.md5("id=" + i + "&nid=" + nid + "&key=cb808529bae6b6be45ecfab29a4889bc&t=" + time)
        );
        webHeaders.put("t", time);
        webHeaders.put("deviceId", deviceId);
        webHeaders.put("Sign", sign);

        String string = net.get(host + String.format(epUrl, i, nid), webHeaders);
        JsonObject parse = Json.parse(string).getAsJsonObject();
        if (parse.get("code").getAsInt() != 200) {
            SpiderDebug.log("glod 获取播放链接失败:" + string);
            return Response.notify("获取播放链接失败");
        }
        String url = parse.get("data").getAsJsonObject().get("playUrl").getAsString();
        return Response.create().url(url).string();
    }

    @Override
    public String categoryContent(String tid, String pg, boolean filter, HashMap<String, String> extend) throws Exception {
        String url = host + "/type/" + tid;
        String string = net.get(url, webHeaders(host));
        List<Vod> vodList = parseFromJson(string, "cate");
        return Response.create().classes(classList).vods(vodList).string();
    }

    @Override
    public String searchContent(String key, boolean quick) throws Exception {
        String string = net.get(host + "vod/search/" + key, webHeaders(host));
        List<Vod> vodList = parseFromJson(string, "search");
        return Response.create().vods(vodList).string();
    }

    private List<Vod> parseFromJson(String string, String type) {
        List<Vod> vodList = new ArrayList<>();
        Document parse = Jsoup.parse(string);
        Elements select = parse.select("script");
        Element data = null;
        for (Element e : select) {
            if (e.html().contains("操作成功")) {
                data = e;
                break;
            }
        }
        if (data == null) {
            SpiderDebug.log("glod 找不到json");
            return vodList;
        }
        String json = data.html().replace("self.__next_f.push(", "").replace(")", "");

        String gson = Json.parse(json).getAsJsonArray().get(1).getAsString().replace("6:", "");
        JsonObject resp = Json.parse(gson).getAsJsonArray().get(3).getAsJsonObject();
        if (type.equals("home")) {
            JsonElement element = resp.get("children").getAsJsonArray().get(3).getAsJsonObject()
                    .get("data").getAsJsonObject().get("data");
            JsonArray vList = element.getAsJsonObject().get("homeNewMoviePageData").getAsJsonObject().get("list").getAsJsonArray();
            getVodList(vList, vodList);
            vList = element.getAsJsonObject().get("homeBroadcastPageData").getAsJsonObject().get("list").getAsJsonArray();
            getVodList(vList, vodList);
            vList = element.getAsJsonObject().get("homeManagerPageData").getAsJsonObject().get("list").getAsJsonArray();
            getVodList(vList, vodList);
            vList = element.getAsJsonObject().get("newestTvPageData").getAsJsonObject().get("list").getAsJsonArray();
            getVodList(vList, vodList);
            vList = element.getAsJsonObject().get("newestCartoonPageData").getAsJsonObject().get("list").getAsJsonArray();
            getVodList(vList, vodList);
        } else if (type.equals("cate")) {
            for (JsonElement jsonElement : resp.get("children").getAsJsonArray().get(3).getAsJsonObject().get("data").getAsJsonArray()) {
                JsonArray objList = jsonElement.getAsJsonObject().get("vodList").getAsJsonObject().get("list").getAsJsonArray();
                getVodList(objList, vodList);
            }
        } else if (type.equals("search")) {
            JsonArray asJsonArray = resp.get("data").getAsJsonObject().get("data").getAsJsonObject()
                    .get("result").getAsJsonObject().get("list").getAsJsonArray();
            getVodList(asJsonArray, vodList);
        }
        return vodList;
    }

    private void getVodList(JsonArray objList, List<Vod> vodList) {
        for (JsonElement oj : objList) {
            JsonObject obj = oj.getAsJsonObject();
            Vod v = Vod.create()
                    .id("/detail/" + obj.get("vodId").getAsString())
                    .name(obj.get("vodName").getAsString())
                    .remarks(obj.get("vodScore").getAsString())
                    .pic(obj.get("vodPic").getAsString());
            vodList.add(v);
        }
    }

    private List<Vod> parseVodList(String string) {
        List<Vod> vodList = new ArrayList<>();
        Document parse = Jsoup.parse(string);
        Elements list = parse.select("div.content-card");
        for (Element element : list) {
            String id = element.select("a").attr("href");
            String title = element.select("div.info-title-box > div.title").text();
            String score = element.select("div.bottom div[class^=score]").text();
            String img = element.select("img").attr("srcset");
            vodList.add(Vod.create().id(id).name(title).pic(host + img).remarks(score));
        }
        return vodList;
    }

    // 老版 Util.base64Decode
    private static String base64Decode(String s) {
        return new String(java.util.Base64.getDecoder().decode(s), Charset.defaultCharset());
    }

    // 老版 Util.webHeaders
    private static HashMap<String, String> webHeaders(String referer) {
        HashMap<String, String> map = new HashMap<>();
        map.put("Content-Type", "text/plain;charset=UTF-8");
        map.put("Accept-Language", "zh-CN,zh;q=0.8,zh-TW;q=0.7,zh-HK;q=0.5,en-US;q=0.3,en;q=0.2");
        map.put("Connection", "keep-alive");
        map.put("User-Agent", Util.CHROME);
        map.put("Accept", "*/*");
        URI uri = URI.create(referer);
        String u = uri.getScheme() + "://" + uri.getHost();
        map.put("Referer", u);
        map.put("Origin", u);
        return map;
    }

    // 老版 Util.sha1Hex
    private static String sha1Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] messageDigest = md.digest(input.getBytes(Charset.defaultCharset()));
            StringBuilder hexString = new StringBuilder();
            for (byte b : messageDigest) {
                String hex = Integer.toHexString(0xff & b);
                if (hex.length() == 1) hexString.append('0');
                hexString.append(hex);
            }
            return hexString.toString();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
