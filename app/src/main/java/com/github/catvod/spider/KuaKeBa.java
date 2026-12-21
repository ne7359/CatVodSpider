package com.github.catvod.spider;

// 移植说明: 由老版 API (lushunming/AndroidCatVodSpider) 移植到新版 FongMi API, 逻辑保持不变。

import android.content.Context;

import com.github.catvod.bean.Class;
import com.github.catvod.utils.Response;
import com.github.catvod.bean.Vod;
import com.github.catvod.utils.Util;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 夸克吧
 *
 * @author lushunming
 */
public class KuaKeBa extends Cloud {

    // 老版 Util.patternQuark
    private static final String PATTERN_QUARK = "(https:\\/\\/pan\\.quark\\.cn\\/s\\/[^\"]+)";

    private final String siteUrl = "https://www.kuakeba.top/yunpan";
    private final String hostUrl = "https://www.kuakeba.top";


    private Map<String, String> getHeader() {
        Map<String, String> header = new HashMap<>();
        header.put("User-Agent", Util.CHROME);
        return header;
    }

    private Map<String, String> getHeaderWithCookie() {
        Map<String, String> header = new HashMap<>();
        header.put("User-Agent", Util.CHROME);
        header.put("cookie", "esc_search_captcha=1; result=43");
        return header;
    }

    @Override
    public void init(Context context, String extend) throws Exception {
        // 网盘初始化失败不影响本类初始化
        initCloud(context, extend);
    }

    @Override
    public String homeContent(boolean filter) {
        List<Class> classes = new ArrayList<>();
        Document doc = Jsoup.parse(net.get(siteUrl, getHeader()));
        Elements elements = doc.select(" div.catleader > ul > li > a");
        for (Element e : elements) {
            String url = e.attr("href");
            String name = e.text();
            classes.add(Class.create().id(url).name(name));
        }

        return Response.create().classes(classes).vods(parseVodListFromDoc(doc)).string();
    }

    private List<Vod> parseVodListFromDoc(Document doc) {
        List<Vod> list = new ArrayList<>();
        Elements elements = doc.select(" article.excerpt");
        for (Element e : elements) {
            String vodId = e.selectFirst(" a").attr("href");
            String vodPic = e.selectFirst(" img").attr("data-src");
            if (!vodPic.startsWith("http")) {
                vodPic = hostUrl + vodPic;
            }
            String vodName = e.selectFirst(" header > h2 > a").text();
            String vodRemarks = "";
            list.add(Vod.create().id(vodId).name(vodName).pic(vodPic).remarks(vodRemarks));
        }
        return list;
    }

    @Override
    public String categoryContent(String tid, String pg, boolean filter, HashMap<String, String> extend) {

        Document doc = Jsoup.parse(net.get(String.format("%s/page/%s", tid, pg), getHeader()));
        List<Vod> list = parseVodListFromDoc(doc);
        int total = (Integer.parseInt(pg) + 1) * 20;
        return Response.create().vods(list).page(Integer.parseInt(pg), Integer.parseInt(pg) + 1, 20, total).string();
    }


    @Override
    public String detailContent(List<String> ids) throws Exception {
        String vodId = ids.get(0);
        Document doc = Jsoup.parse(net.get(vodId, getHeader()));

        Vod item = Vod.create();
        item.id(vodId);
        item.name(doc.selectFirst(" h1.article-title > a").text());
        item.pic(doc.selectFirst("  img").attr("src"));
        item.area(getStrByRegex(Pattern.compile("导演:(.*?)<br"), doc.html()));
        item.director(getStrByRegex(Pattern.compile("地区:(.*?)<br"), doc.html()));
        item.actor(getStrByRegex(Pattern.compile("主演:(.*?)<br"), doc.html()));
        item.year(getStrByRegex(Pattern.compile("上映日期:(.*?)<br"), doc.html()));
        item.remarks("");
        item.content(getStrByRegex(Pattern.compile("<h2>剧情简介</h2>\n(.*?)</p>"), doc.html()).replace("<p>", ""));

        List<String> shareLinks = new ArrayList<>();
        List<String> tags = new ArrayList<>();
        for (Element element : doc.select("article.article-content p a")) {
            if (element.attr("href").matches(PATTERN_QUARK)) {
                shareLinks.add(element.attr("href").trim());
            } else if (element.attr("href").contains("tag")) {
                tags.add(element.attr("href"));
            }
        }

        item.typeName(String.join(",", tags));

        item.playUrl(super.detailContentVodPlayUrl(shareLinks));
        item.playFrom(super.detailContentVodPlayFrom(shareLinks));

        return Response.create().vod(item).string();
    }

    private String getStrByRegex(Pattern pattern, String str) {
        Matcher matcher = pattern.matcher(str);
        if (matcher.find()) return matcher.group(1).trim();
        return "";
    }

    @Override
    public String searchContent(String key, boolean quick) throws Exception {
        return searchContent(key, "1");
    }

    @Override
    public String searchContent(String key, boolean quick, String pg) throws Exception {
        return searchContent(key, pg);
    }

    private String searchContent(String key, String pg) {
        String searchURL = siteUrl + String.format("/?s=%s", URLEncoder.encode(key));
        String html = net.get(searchURL, getHeaderWithCookie());
        Document doc = Jsoup.parse(html);

        return Response.create().vods(parseVodListFromDoc(doc)).string();
    }
}