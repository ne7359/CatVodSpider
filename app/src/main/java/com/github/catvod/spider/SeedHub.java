package com.github.catvod.spider;

import android.content.Context;

import com.github.catvod.bean.Class;
import com.github.catvod.bean.Filter;
import com.github.catvod.bean.Value;
import com.github.catvod.bean.Vod;
import com.github.catvod.utils.Response;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

import java.net.URLEncoder;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * @author lushunming
 * SeedHub（原 SeedHub.kt，老版 API），翻译为 Java 并移植到 FongMi 新版 API：
 * Result->Response、OkHttp.string->net.get、Util.MOBILE/getStrByRegex 类内复刻、
 * 协程并行抓分享链->线程池。仍继承 Cloud，播放走 Cloud.playerContent。
 */
public class SeedHub extends Cloud {

    // 老版 Util.MOBILE
    private static final String MOBILE = "Mozilla/5.0 (Linux; Android 6.0; Nexus 5 Build/MRA58N) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/142.0.0.0 Mobile Safari/537.36 Edg/142.0.0.0";

    private final String siteUrl = "https://seedhub.pro";
    private final Pattern regexCategory = Pattern.compile("/vodtype/(\\w+).html");
    private final Pattern regexPageTotal = Pattern.compile("\\$\\(\"\\.mac_total\"\\)\\.text\\('(\\d+)'\\);");

    private JsonObject extend;

    private Map<String, String> getHeader() {
        Map<String, String> header = new HashMap<>();
        header.put("User-Agent", MOBILE);
        return header;
    }

    @Override
    public void init(Context context, String extend) throws Exception {
        // 解析失败不影响本类初始化；网盘初始化失败也不影响本类初始化
        try {
            this.extend = JsonParser.parseString(extend).getAsJsonObject();
        } catch (Exception e) {
            this.extend = null;
        }
        initCloud(context, "");
    }

    @Override
    public String homeContent(boolean filter) throws Exception {
        List<Class> classes = new ArrayList<>();
        LinkedHashMap<String, List<Filter>> filters = new LinkedHashMap<>();

        String html = net.get(siteUrl, getHeader());
        Document doc = Jsoup.parse(html);

        parseClassFromDoc(doc, classes);
        if (filter) {
            parseFilterFromDoc(doc, filters);
        }

        return Response.create().classes(classes).vods(parseVodListFromDoc(doc)).filters(filters).string();
    }

    private void parseFilterFromDoc(Document doc, LinkedHashMap<String, List<Filter>> filters) {
        Elements groups = doc.select("div.sidebar-group");
        for (Element group : groups) {
            Element clazz = group.selectFirst("p.sidebar-heading a");
            if (clazz != null && clazz.attr("href").startsWith("/")) {
                String url = clazz.attr("href");
                Elements filter = group.select("ul.sidebar-sub-headers>li.sidebar-sub-header>a");
                List<Filter> filterList = new ArrayList<>();
                List<Value> values = new ArrayList<>();
                for (Element f : filter) {
                    values.add(Value.create().n(f.text()).v(f.attr("href")));
                }
                filterList.add(Filter.create().key("0").name("分类").value(values));
                filters.put(url, filterList);
            }
        }
    }

    /**
     * 获取分类
     */
    private void parseClassFromDoc(Document doc, List<Class> classes) {
        Elements navs = doc.select("div.nav-item");
        for (Element nav : navs) {
            Element link = nav.selectFirst("a");
            if (link != null && link.attr("href").startsWith("/")) {
                classes.add(Class.create().id(link.attr("href")).name(link.text()));
            }
        }
    }

    @Override
    public String categoryContent(String tid, String pg, boolean filter, HashMap<String, String> extend) throws Exception {
        String urlParams = tid;
        if (extend != null && !extend.isEmpty()) {
            for (String key : extend.keySet()) {
                urlParams = extend.get(key);
            }
        }
        Document doc = Jsoup.parse(net.get(String.format("%s%s?page=%s", siteUrl, urlParams, pg), getHeader()));
        int page = Integer.parseInt(pg);
        int limit = 20;
        int total = Integer.MAX_VALUE;

        return Response.create().vods(parseVodListFromDoc(doc)).page(page, 0, limit, total).string();
    }

    private List<Vod> parseVodListFromDoc(Document doc) {
        List<Vod> list = new ArrayList<>();
        Elements elements = doc.select("div.cover");
        for (Element e : elements) {
            String vodId = e.selectFirst(" a").attr("href");
            String vodPic = e.selectFirst("img").attr("src");
            if (!vodPic.startsWith("http")) {
                vodPic = siteUrl + vodPic;
            }
            String vodName = e.selectFirst("h2").text();
            String vodRemarks = e.select("ul >li").text();
            list.add(Vod.create().id(vodId).name(vodName).pic(vodPic).remarks(vodRemarks));
        }
        return list;
    }

    @Override
    public String detailContent(List<String> ids) throws Exception {
        String vodId = ids.get(0);
        Document doc = Jsoup.parse(net.get(siteUrl + vodId, getHeader()));
        String infos = doc.select("div.cover-container >ul > li").text().replace(" ", "");
        Vod item = Vod.create().id(vodId)
                .name(doc.selectFirst("h1").text())
                .pic(doc.selectFirst("div.cover-container img").attr("src"))
                .area(getStrByRegex(Pattern.compile("制片国家/地区:(.*?)语言:"), infos))
                .typeName(getStrByRegex(Pattern.compile("类型:(.*?)制片"), infos))
                .director(getStrByRegex(Pattern.compile("导演:(.*?)制片"), infos))
                .actor(getStrByRegex(Pattern.compile("主演:(.*?)类型"), infos))
                .year(getStrByRegex(Pattern.compile("首播:(.*?)集数"), infos))
                .remarks(getStrByRegex(Pattern.compile("豆瓣评分:(.*?)常用标签"), infos))
                .content(doc.select("div.content > p").text());

        List<String> shareLinks = new CopyOnWriteArrayList<>();
        Elements docEle = doc.select("ul.pan-links > li > a");
        List<Element> targets = new ArrayList<>();
        for (String type : new String[]{"uc", "baidu", "quark"}) {
            int count = 0;
            for (Element element : docEle) {
                if (element.attr("data-link").contains(type) && count < 2) {
                    targets.add(element);
                    count++;
                }
            }
        }

        ExecutorService executor = Executors.newFixedThreadPool(Math.max(1, targets.size()));
        try {
            List<Future<?>> jobs = new ArrayList<>();
            for (Element element : targets) {
                jobs.add(executor.submit(() -> {
                    String link = siteUrl + element.attr("href");
                    link = reEncodeMovieTitle(link);
                    String string = net.get(link, getHeader());
                    String href = Jsoup.parse(string).select("a.direct-pan").attr("href");
                    if (!href.isEmpty()) {
                        shareLinks.add(href);
                    }
                    return null;
                }));
            }
            for (Future<?> job : jobs) job.get();
        } finally {
            executor.shutdown();
        }

        item.playUrl(super.detailContentVodPlayUrl(new ArrayList<>(shareLinks)));
        item.playFrom(super.detailContentVodPlayFrom(new ArrayList<>(shareLinks)));

        return Response.create().vod(item).string();
    }

    // 老版用 okhttp HttpUrl 把 movie_title 参数重新 URL 编码
    private String reEncodeMovieTitle(String link) throws Exception {
        int idx = link.indexOf("movie_title=");
        if (idx < 0) return link;
        int start = idx + "movie_title=".length();
        int end = link.indexOf('&', start);
        if (end < 0) end = link.length();
        String title = java.net.URLDecoder.decode(link.substring(start, end), Charset.defaultCharset().name());
        return link.substring(0, start)
                + URLEncoder.encode(title, Charset.defaultCharset().name())
                + link.substring(end);
    }

    @Override
    public String searchContent(String key, boolean quick) throws Exception {
        return searchContent(key, "1");
    }

    @Override
    public String searchContent(String key, boolean quick, String pg) throws Exception {
        return searchContent(key, pg);
    }

    private String searchContent(String key, String pg) throws Exception {
        String searchURL = siteUrl + String.format("/s/%s/?page=%s",
                URLEncoder.encode(key, Charset.defaultCharset().name()), pg);
        String html = net.get(searchURL, getHeader());
        Document doc = Jsoup.parse(html);

        return Response.create().vods(parseVodListFromDoc(doc)).string();
    }

    // 老版 Util.getStrByRegex
    private static String getStrByRegex(Pattern pattern, String str) {
        Matcher matcher = pattern.matcher(str);
        if (matcher.find()) return matcher.group(1).trim();
        return "";
    }
}
