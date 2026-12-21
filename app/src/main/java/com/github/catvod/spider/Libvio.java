package com.github.catvod.spider;

// 移植说明: 由老版 API (lushunming/AndroidCatVodSpider) 移植到新版 FongMi API, 逻辑保持不变。

import android.content.Context;
import com.github.catvod.bean.Class;
import com.github.catvod.utils.Response;
import com.github.catvod.bean.Vod;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.utils.Json;
import com.google.gson.JsonElement;
import org.json.JSONObject;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

import java.net.URLEncoder;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class Libvio extends Cloud {

    private static String siteUrl = "https://www.libvio.link/";


    private static final String MOBILE_UA = "Mozilla/5.0 (Linux; Android 11; M2007J3SC Build/RKQ1.200826.002; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/77.0.3865.120 MQQBrowser/6.2 TBS/045714 Mobile Safari/537.36";

    private HashMap<String, String> getHeaders() {
        HashMap<String, String> headers = new HashMap<>();
        headers.put("User-Agent", MOBILE_UA);

        return headers;
    }

    private HashMap<String, String> getHeaders(String refer) {
        HashMap<String, String> headers = new HashMap<>();
        headers.put("User-Agent", MOBILE_UA);
        headers.put("Referer", refer);

        return headers;
    }

    @Override
    public void init(Context context, String extend) throws Exception {
        initCloud(context, extend);
        // 站点跳转解析失败时保留默认站点，不影响本类初始化
        String site = resolveSiteLink(extend, " a", "可用");
        if (site != null) siteUrl = site;
        SpiderDebug.log("libvio跳转地址 =====>" + siteUrl); // js_debug.log
    }

    @Override
    public String homeContent(boolean filter) throws Exception {
        List<Vod> list = new ArrayList<>();
        List<Class> classes = new ArrayList<>();


        String link = siteUrl;
        Document doc = Jsoup.parse(net.get(link, getHeaders()));
        for (Element element : doc.select("ul.stui-header__menu > li > a")) {
            classes.add(Class.create().id(element.attr("href").replace(".html", "")).name(element.text()));
        }

        for (Element element : doc.select("ul.stui-vodlist > li > div > a")) {

            String pic = element.attr("data-original");
            String url = element.attr("href");
            String name = element.attr("title");
            if (!pic.startsWith("http")) {
                pic = siteUrl + pic;
            }
            String id = url.split("/")[2];
            list.add(Vod.create().id(id).name(name).pic(pic));

        }
        return Response.create().classes(classes).vods(list).string();
    }

    public String MD5(String string) {
        // 创建 MD5 实例
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            // 计算 MD5 哈希值
            byte[] hashBytes = md.digest(string.getBytes());

            // 将字节数组转换为十六进制字符串表示
            StringBuilder hexString = new StringBuilder();
            for (byte hashByte : hashBytes) {
                String hex = Integer.toHexString(0xff & hashByte);
                if (hex.length() == 1) {
                    hexString.append('0');
                }
                hexString.append(hex);
            }

            // 输出加密后的 MD5 字符串
            System.out.println("MD5 加密: " + hexString.toString());
            return hexString.toString();
        } catch (NoSuchAlgorithmException e) {
            e.printStackTrace();
        }
        return "";
    }

    @Override
    public String categoryContent(String tid, String pg, boolean filter, HashMap<String, String> extend) throws Exception {
        List<Vod> list = new ArrayList<>();

        String target = siteUrl + tid + "-" + pg + ".html";
        Document doc = Jsoup.parse(net.get(target, getHeaders()));
        for (Element element : doc.select("ul.stui-vodlist > li > div > a")) {

            String pic = element.attr("data-original");
            String url = element.attr("href");
            String name = element.attr("title");
            if (!pic.startsWith("http")) {
                pic = siteUrl + pic;
            }
            String id = url.split("/")[2];
            list.add(Vod.create().id(id).name(name).pic(pic));

        }

        Integer total = (Integer.parseInt(pg) + 1) * 20;
        return Response.create().vods(list).page(Integer.parseInt(pg), Integer.parseInt(pg) + 1, 20, total).string();
    }

    @Override
    public String detailContent(List<String> ids) throws Exception {
        Document doc = Jsoup.parse(net.get(siteUrl.concat("/detail/").concat(ids.get(0)), getHeaders()));
        String name = doc.select("body > div:nth-child(3) > div.row > div > div > div > div.stui-content > div.stui-content__detail > h1").text();
        String pic = doc.select("div.stui-content__thumb > a >img").attr("data-original");
        // 播放源
        Elements tabs = doc.select("div.stui-vodlist__head > div > h3");
        Elements list = doc.select("div.stui-vodlist__head > ul.stui-content__playlist  ");

        PlayBuilder builder = new PlayBuilder();
        List<String> quarkList = new ArrayList<>();
        for (int i = 0; i < tabs.size(); i++) {
            List<PlayBuilder.PlayUrl> playUrls = new ArrayList<>();

            String tabName = tabs.get(i).text();

            Elements li = list.get(i).select("a");
            for (Element element : li) {
                if (tabName.contains("夸克") || tabName.contains("UC")) {
                    quarkList.add(element.attr("href"));
                } else {
                    PlayBuilder.PlayUrl playUrl = new PlayBuilder.PlayUrl();
                    playUrl.name = element.text();
                    playUrl.url = element.attr("href").replace("/play/", "");
                    playUrls.add(playUrl);
                }

            }
            if (!tabName.contains("夸克") && !tabName.contains("UC")) {
                builder.append(tabName, playUrls);
            }
        }
        List<String> shareLinks = new ArrayList<>();
        String quarkNames = "";
        String quarkUrls = "";

        if (!quarkList.isEmpty()) {
            for (String s : quarkList) {
                Document detailPageDoc = Jsoup.parse(net.get(siteUrl.concat(s), getHeaders()));
                Matcher matcher = Pattern.compile("player_aaaa=(.*?)</script>").matcher(detailPageDoc.html());
                String json = matcher.find() ? matcher.group(1) : "";
                org.json.JSONObject player = new JSONObject(json);
                String url = player.getString("url");
                shareLinks.add(url);
            }
            quarkUrls = super.detailContentVodPlayUrl(shareLinks);
            quarkNames = super.detailContentVodPlayFrom(shareLinks);
        }

        PlayBuilder.BuildResult result = builder.build();

        Vod vod = Vod.create();
        vod.id(ids.get(0));
        vod.pic(siteUrl + pic);
        vod.name(name);
        vod.playFrom(result.vodPlayFrom + "$$$" + quarkNames);
        vod.playUrl(result.vodPlayUrl + "$$$" + quarkUrls);
        return Response.create().vod(vod).string();
    }

    @Override
    public String searchContent(String key, boolean quick) throws Exception {
        List<Vod> list = new ArrayList<>();
        Document doc = Jsoup.parse(net.get(siteUrl.concat("/search/-------------.html?wd=").concat(URLEncoder.encode(key)), getHeaders()));
        for (Element element : doc.select("ul.stui-vodlist > li > div > a")) {

            String pic = element.attr("data-original");
            String url = element.attr("href");
            String name = element.attr("title");
            if (!pic.startsWith("http")) {
                pic = siteUrl + pic;
            }
            String id = url.split("/")[2];
            list.add(Vod.create().id(id).name(name).pic(pic));

        }
        return Response.create().vods(list).string();
    }

    @Override
    public String playerContent(String flag, String id, List<String> vipFlags) throws Exception {
        if (flag.contains("quark")) {
            return super.playerContent(flag, id, vipFlags);
        }
        String target = siteUrl.concat("/play/").concat(id);
        Document doc = Jsoup.parse(net.get(target));
        Matcher matcher = Pattern.compile("player_aaaa=(.*?)</script>").matcher(doc.html());
        String json = matcher.find() ? matcher.group(1) : "";
        org.json.JSONObject player = new JSONObject(json);
        String url = player.getString("url");
        String from = player.getString("from");
        String next = player.getString("link_next");
        String vodid = player.getString("id");
        String nid = player.getString("nid");
        String paurl = net.get(siteUrl + "/static/player/" + from + ".js");
        Matcher matcher1 = Pattern.compile(" src=\"(.*?)'").matcher(paurl);
        paurl = matcher1.find() ? matcher1.group(1) : "";
        String purl = paurl + url + "&next=" + next + "&id=" + vodid + "&nid=" + nid;
        if (!purl.startsWith("http")) {
            purl = siteUrl.replace("www.", "") + purl;
        }
        String playUrl = net.get(purl, getHeaders(target.replace("www.", "")));

        String realUrl = getVar(playUrl, "vid");

        return Response.create().url(realUrl).header(getHeaders()).string();
    }

    // 老版 Vod.VodPlayBuilder 复刻 (新版 bean.Vod 无此内部类)
    private static class PlayBuilder {
        private final List<String> vodPlayFrom = new ArrayList<>();
        private final List<String> vodPlayUrl = new ArrayList<>();

        PlayBuilder append(String playFrom, List<PlayUrl> playUrl) {
            vodPlayFrom.add(playFrom);
            List<String> list = new ArrayList<>();
            for (PlayUrl url : playUrl) list.add(url.name.replace("m3u8", "") + '$' + url.url);
            vodPlayUrl.add(String.join("#", list));
            return this;
        }

        BuildResult build() {
            BuildResult result = new BuildResult();
            result.vodPlayFrom = String.join("$$$", vodPlayFrom);
            result.vodPlayUrl = String.join("$$$", vodPlayUrl);
            return result;
        }

        static class BuildResult {
            String vodPlayFrom;
            String vodPlayUrl;
        }

        static class PlayUrl {
            String name;
            String url;
        }
    }

    // 老版 Util.getVar/checkVar 复刻
    private static String getVar(String data, String param) {
        for (String var : data.split("var")) if (var.contains(param)) return checkVar(var);
        return "";
    }

    private static String checkVar(String var) {
        if (var.contains("'")) return var.split("'")[1];
        if (var.contains("\"")) return var.split("\"")[1];
        return "";
    }
}