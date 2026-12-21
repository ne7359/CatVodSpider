package com.github.catvod.spider;

// 移植说明: 由老版 API (lushunming/AndroidCatVodSpider) 移植到新版 FongMi API, 逻辑保持不变。

import android.content.Context;

import com.github.catvod.bean.Class;
import com.github.catvod.bean.Filter;
import com.github.catvod.bean.Value;
import com.github.catvod.utils.Response;
import com.github.catvod.bean.Vod;
import com.github.catvod.crawler.Spider;
import com.github.catvod.utils.Util;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.FormBody;
import okhttp3.Request;
import okhttp3.RequestBody;

/**
 * @author zhixc
 * 新版6V电影网
 */
public class Xb6v extends Cloud {

    // 老版 Util.patternQuark
    private static final String PATTERN_QUARK = "(https:\\/\\/pan\\.quark\\.cn\\/s\\/[^\"]+)";
    // 老版 Util.RULE
    private static final Pattern RULE = Pattern.compile("http((?!http).){12,}?\\.(m3u8|mp4|mkv|flv|mp3|m4a|aac)\\?.*|http((?!http).){12,}\\.(m3u8|mp4|mkv|flv|mp3|m4a|aac)|http((?!http).)*?video/tos*");

    private final String siteUrl = "https://www.xb6v.com";
    private String nextSearchUrlPrefix;
    private String nextSearchUrlSuffix;

    private Map<String, String> getHeader() {
        Map<String, String> header = new HashMap<>();
        header.put("User-Agent", Util.CHROME);
        header.put("Referer", siteUrl + "/");
        return header;
    }

    private Map<String, String> getDetailHeader() {
        Map<String, String> header = new HashMap<>();
        header.put("User-Agent", Util.CHROME);
        return header;
    }

    @Override
    public void init(Context context, String extend) throws Exception {
        // 网盘初始化失败不影响本类初始化
        initCloud(context, extend);
    }

    @Override
    public String homeContent(boolean filter) throws Exception {
        List<Class> classes = new ArrayList<>();
        String html = net.get(siteUrl, getHeader());
        Document doc = Jsoup.parse(html);
        Elements elements = doc.select("#menus > li > a");
        LinkedHashMap<String, List<Filter>> filters = new LinkedHashMap<>();
        for (int i = 0; i < elements.size(); i++) {
            if (i < 2 || i == elements.size() - 1) continue;
            Element e = elements.get(i);
            String typeId = e.attr("href");
            String typeName = e.text();
            if (typeName.equals("电视剧")) {
                List<Value> values = new ArrayList<>();
                values.add(Value.create().n("不限").v(""));
                for (Element a : e.nextElementSibling().select("a")) {
                    values.add(Value.create().n(a.text()).v(a.attr("href").replaceAll(typeId, "")));
                }
                List<Filter> filterList = new ArrayList<>();
                filterList.add(Filter.create().key("cateId").name("类型").value(values));
                filters.put(typeId, filterList);
            }
            classes.add(Class.create().id(typeId).name(typeName));
        }
        return Response.create().classes(classes).vods(parseVodListFromDoc(doc)).filters(filters).string();
    }

    private List<Vod> parseVodListFromDoc(String html) {
        return parseVodListFromDoc(Jsoup.parse(html));
    }

    private List<Vod> parseVodListFromDoc(Document doc) {
        Elements items = doc.select("#post_container .post_hover");
        List<Vod> list = new ArrayList<>();
        for (Element item : items) {
            Element element = item.select("[class=zoom]").get(0);
            String vodId = element.attr("href");
            String name = element.attr("title").replaceAll("</?[^>]+>", "");
            String pic = element.select("img").attr("src");
            String remark = item.select("[rel=category tag]").text();
            list.add(Vod.create().id(vodId).name(name).pic(pic).remarks(remark));
        }
        return list;
    }

    @Override
    public String categoryContent(String tid, String pg, boolean filter, HashMap<String, String> extend) throws Exception {
        String cateId = extend.get("cateId") == null ? "" : extend.get("cateId");
        String cateUrl = siteUrl + tid + cateId;
        if (!pg.equals("1")) cateUrl += "index_" + pg + ".html";
        String html = net.get(cateUrl, getHeader());
        Document doc = Jsoup.parse(html);
        String href = doc.select(".pagination > a").last().attr("href");
        int page = Integer.parseInt(pg);
        int count = Integer.parseInt(getStrByRegex(Pattern.compile("index_(.*?).html"), href));
        int limit = 18;
        Elements items = doc.select("#post_container .post_hover");
        int total = page == count ? (page - 1) * limit + items.size() : count * limit;
        return Response.create().vods(parseVodListFromDoc(doc)).page(page, count, limit, total).string();
    }

    @Override
    public String detailContent(List<String> ids) throws Exception {
        String vodId = ids.get(0);
        String detailUrl = siteUrl + vodId;
        String html = net.get(detailUrl, getDetailHeader());
        Document doc = Jsoup.parse(html);
        Elements sourceList = doc.select("#post_content");

        PlayBuilder builder = new PlayBuilder();


        for (Element source : sourceList) {
            //磁力
            Elements aList = source.select("table a");
            String circuitName = "磁力线路";
            List<PlayBuilder.PlayUrl> list = new ArrayList<>();
            for (Element a : aList) {
                String episodeUrl = a.attr("href");
                String episodeName = a.text();
                PlayBuilder.PlayUrl playUrl = new PlayBuilder.PlayUrl();
                playUrl.name = episodeName;
                playUrl.url = episodeUrl;
                list.add(playUrl);
                if (!episodeUrl.toLowerCase().startsWith("magnet")) continue;

            }
            builder.append(circuitName, list);

        }

        List<String> shareLinks = new ArrayList<>();
        Elements sourceList2 = doc.select("div.context > div.box");
        for (Element element : sourceList2) {
            String catName = element.select("h3").text();
            List<PlayBuilder.PlayUrl> playUrls = new ArrayList<>();
            int count = 0;
            for (Element a : element.select("a")) {
                String url = a.attr("href");
                String name = a.text();
                if (url.matches(PATTERN_QUARK)) {
                    shareLinks.add(url);
                } else {
                    PlayBuilder.PlayUrl playUrl = new PlayBuilder.PlayUrl();
                    playUrl.name = name;
                    playUrl.url = url;
                    playUrls.add(playUrl);
                    count++;
                }
            }
            if (count > 0) {
                builder.append(catName, playUrls);
            }

        }
        String quarkNames = "";
        String quarkUrls = "";
        if (!shareLinks.isEmpty()) {
            quarkUrls = super.detailContentVodPlayUrl(shareLinks);
            quarkNames = super.detailContentVodPlayFrom(shareLinks);

        }

        PlayBuilder.BuildResult result = builder.build();

        String partHTML = doc.select(".context").html();
        String name = doc.select(".article_container > h1").text();
        String pic = doc.select("#post_content img").attr("src");
        String typeName = getStrByRegex(Pattern.compile("◎类　　别　(.*?)<br>"), partHTML);
        if (typeName.equals("")) typeName = doc.select("[rel=category tag]").text();
        String year = getStrByRegex(Pattern.compile("◎年　　代　(.*?)<br>"), partHTML);
        if (year.equals("")) year = getStrByRegex(Pattern.compile("首播:(.*?)<br>"), partHTML);
        String area = getStrByRegex(Pattern.compile("◎产　　地　(.*?)<br>"), partHTML);
        if (area.equals("")) area = getStrByRegex(Pattern.compile("地区:(.*?)<br>"), partHTML);
        String remark = getStrByRegex(Pattern.compile("◎上映日期　(.*?)<br>"), partHTML);
        String actor = getActorOrDirector(Pattern.compile("◎演　　员　(.*?)</p>"), partHTML);
        if (actor.equals("")) actor = getActorOrDirector(Pattern.compile("◎主　　演　(.*?)</p>"), partHTML);
        if (actor.equals("")) actor = getActorOrDirector(Pattern.compile("主演:(.*?)<br>"), partHTML);
        String director = getActorOrDirector(Pattern.compile("◎导　　演　(.*?)<br>"), partHTML);
        if (director.equals("")) director = getActorOrDirector(Pattern.compile("导演:(.*?)<br>"), partHTML);
        String description = getDescription(Pattern.compile("◎简　　介(.*?)<hr>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL), partHTML);
        if (description.equals(""))
            description = getDescription(Pattern.compile("简介(.*?)</p>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL), partHTML);

        Vod vod = Vod.create();
        vod.id(ids.get(0));
        vod.name(name);
        vod.pic(pic);
        vod.typeName(typeName);
        vod.year(year);
        vod.area(area);
        vod.remarks(remark);
        vod.actor(actor);
        vod.director(director);
        vod.content(description);
        vod.playFrom(result.vodPlayFrom + "$$$" + quarkNames);
        vod.playUrl(result.vodPlayUrl + "$$$" + quarkUrls);

        return Response.create().vod(vod).string();
    }

    private String getStrByRegex(Pattern pattern, String str) {
        Matcher matcher = pattern.matcher(str);
        if (matcher.find()) return matcher.group(1).trim();
        return "";
    }

    private String getActorOrDirector(Pattern pattern, String str) {
        return getStrByRegex(pattern, str).replaceAll("<br>", "").replaceAll("&nbsp;", "").replaceAll("&amp;", "").replaceAll("middot;", "・").replaceAll("　　　　　", ",").replaceAll("　　　　 　", ",").replaceAll("　", "");
    }

    private String getDescription(Pattern pattern, String str) {
        return getStrByRegex(pattern, str).replaceAll("</?[^>]+>", "").replaceAll("\n", "").replaceAll("&amp;", "").replaceAll("middot;", "・").replaceAll("ldquo;", "【").replaceAll("rdquo;", "】").replaceAll("　", "");
    }

    @Override
    public String searchContent(String key, boolean quick) throws Exception {
        return searchContent(key, quick, "1");
    }

    @Override
    public String searchContent(String key, boolean quick, String pg) throws Exception {
        String searchUrl = siteUrl + "/e/search/index.php";
        if (pg.equals("1")) {
            RequestBody formBody = new FormBody.Builder().add("show", "title").add("tempid", "1").add("tbname", "article").add("mid", "1").add("dopost", "search").add("submit", "").addEncoded("keyboard", key).build();
            Request request = new Request.Builder().url(searchUrl).addHeader("User-Agent", Util.CHROME).addHeader("Origin", siteUrl).addHeader("Referer", siteUrl + "/").post(formBody).build();
            okhttp3.Response response = new okhttp3.OkHttpClient().newCall(request).execute();
            String[] split = String.valueOf(response.request().url()).split("\\?searchid=");
            nextSearchUrlPrefix = split[0] + "index.php?page=";
            nextSearchUrlSuffix = "&searchid=" + split[1];
            return Response.create().vods(parseVodListFromDoc(response.body().string())).string();
        } else {
            int page = Integer.parseInt(pg) - 1;
            searchUrl = nextSearchUrlPrefix + page + nextSearchUrlSuffix;
            return Response.create().vods(parseVodListFromDoc(net.get(searchUrl, getHeader()))).string();
        }
    }

    @Override
    public String playerContent(String flag, String id, List<String> vipFlags) throws Exception {
        if (id.startsWith("magnet")) {
            return Response.create().url(id).string();
        }
        if (flag.contains("quark")) {
            return super.playerContent(flag, id, vipFlags);
        }


        Document doc = Jsoup.parse(net.get(siteUrl + id));
        String url = findByRegex(RULE.pattern(), doc.html(), 0);

        if (url.isBlank()) {
            String iframeSrc = doc.select("iframe").attr("src");
            Document iframeDoc = Jsoup.parse(net.get(iframeSrc));
            url = findByRegex(RULE.pattern(), iframeDoc.html(), 0);

        }
        return Response.create().url(url).string();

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

    // 老版 Util.findByRegex 复刻
    private static String findByRegex(String regex, String content, int group) {
        Matcher matcher = Pattern.compile(regex).matcher(content);
        return matcher.find() ? matcher.group(group) : "";
    }
}
