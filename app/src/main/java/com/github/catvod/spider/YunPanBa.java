package com.github.catvod.spider;

// 移植说明: 由老版 API (lushunming/AndroidCatVodSpider) 移植到新版 FongMi API, 逻辑保持不变。

import android.content.Context;
import com.github.catvod.bean.Class;
import com.github.catvod.utils.Response;
import com.github.catvod.bean.Vod;
import com.github.catvod.utils.Json;
import com.github.catvod.utils.Util;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 夸克吧
 *
 * @author lushunming
 */
public class YunPanBa extends Cloud {

    // 老版 Util.patternQuark
    private static final String PATTERN_QUARK = "(https:\\/\\/pan\\.quark\\.cn\\/s\\/[^\"]+)";
    // 老版 Util.patternUC
    private static final String PATTERN_UC = "(https:\\/\\/drive\\.uc\\.cn\\/s\\/[^\"]+)";
    // 老版 Util.patternAli
    private static final String PATTERN_ALI = "(https:\\/\\/www\\.aliyundrive\\.com\\/s\\/[^\"]+|https:\\/\\/www\\.alipan\\.com\\/s\\/[^\"]+)";

    private final String siteUrl = "https://yunpan8.cc/";
    private final String hostUrl = siteUrl;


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
        String temp = siteUrl + "api/discussions?include=user%2ClastPostedUser%2Ctags%2Ctags.parent%2CfirstPost&sort&page%5Boffset%5D=0";

        String resultStr = net.get(temp, getHeader());

        classes.add(Class.create().id("yingshi").name("影视"));
        classes.add(Class.create().id("dongman").name("动漫"));
        return Response.create().classes(classes).vods(parseVodListFromDoc(resultStr)).string();
    }

    private List<Vod> parseVodListFromDoc(String resultStr) {
        JsonObject json = Json.safeObject(Json.parse(resultStr));
        JsonArray arrays = json.get("data").getAsJsonArray();

        List<Vod> list = new ArrayList<>();
        for (JsonElement array : arrays) {
            JsonObject data = array.getAsJsonObject();
            String vodId = data.get("id").getAsString();
            String vodPic = "";
            JsonObject attributes = data.get("attributes").getAsJsonObject();
            String title = attributes.get("title").getAsString();
            String vodRemarks = "";
            String vodName = "";
            if (title.contains("（")) {
                vodName = title.split("（")[0];
                vodRemarks = title.split("（")[1];
            } else {
                vodName = title;
                vodRemarks = title;
            }

            list.add(Vod.create().id(vodId).name(vodName).pic(vodPic).remarks(vodRemarks));
        }
        return list;
    }

    @Override
    public String categoryContent(String tid, String pg, boolean filter, HashMap<String, String> extend) {
        int pageSize = 20;
        String temp = siteUrl + "api/discussions?include=user%2ClastPostedUser%2Ctags%2Ctags.parent%2CfirstPost&filter%5Btag%5D=" + tid + "&sort&page%5Boffset%5D=" + (Integer.parseInt(pg) - 1) * pageSize;
        String resultStr = net.get(temp, getHeader());
        List<Vod> list = parseVodListFromDoc(resultStr);
        int total = (Integer.parseInt(pg) + 1) * 20;
        return Response.create().vods(list).page(Integer.parseInt(pg), Integer.parseInt(pg) + 1, pageSize, total).string();
    }


    @Override
    public String detailContent(List<String> ids) throws Exception {
        String vodId = ids.get(0);
        Document doc = Jsoup.parse(net.get(siteUrl + "d/" + vodId, getHeader()));

        Vod item = Vod.create();
        item.id(vodId);
        item.name(doc.selectFirst("  div.container  > h1").text());
        item.pic(doc.selectFirst("  div.Post-body > p > img").attr("src"));


        List<String> shareLinks = new ArrayList<>();
        for (Element element : doc.select("div.Post-body > p > a")) {
            if (element.attr("href").matches(PATTERN_QUARK)) {
                shareLinks.add(element.attr("href").trim());
            } else if (element.attr("href").matches(PATTERN_UC)) {
                shareLinks.add(element.attr("href").trim());
            } else if (element.attr("href").matches(PATTERN_ALI)) {
                shareLinks.add(element.attr("href").trim());
            } else if (element.attr("href").startsWith("https://pan.baidu.com")) { // 老版 BaiDuPan.URL_START
                shareLinks.add(element.attr("href").trim());
            }
        }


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
        int pageSize = 20;
        String temp = siteUrl + "api/discussions?include=user%2ClastPostedUser%2CmostRelevantPost%2CmostRelevantPost.user%2Ctags%2Ctags.parent%2CfirstPost&filter%5Bq%5D=" + URLEncoder.encode(key) + "&sort&page%5Boffset%5D=" + (Integer.parseInt(pg) - 1) * pageSize;

        String resultStr = net.get(temp, getHeader());


        return Response.create().vods(parseVodListFromDoc(resultStr)).string();
    }
}