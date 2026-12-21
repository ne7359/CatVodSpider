package com.github.catvod.spider;

// 移植说明: 由老版 API (lushunming/AndroidCatVodSpider) 移植到新版 FongMi API, 逻辑保持不变。

import com.github.catvod.utils.Response;
import com.github.catvod.bean.Vod;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.utils.Util;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

import java.net.URLEncoder;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * @author zhixc
 */
public class TianYiSo extends Cloud {

    private final String URL = "https://www.tianyiso.com/";

    private Map<String, String> getHeader() {
        Map<String, String> header = new HashMap<>();
        header.put("User-Agent", Util.CHROME);
        return header;
    }

    private Map<String, String> getSearchHeader() {
        Map<String, String> header = getHeader();
        header.put("referer", URL);
        header.put("Origin", URL);
        return header;
    }

    @Override
    public String searchContent(String key, boolean quick) throws Exception {

        List<Vod> list = new ArrayList<>();
        String url = URL + "search?k=" + URLEncoder.encode(key, Charset.defaultCharset().name());
        String result = net.get(url, getSearchHeader());
        Elements links = Jsoup.parse(result).select("a");
        for (Element link : links) {
            String path = link.attr("href");
            if (path.startsWith("/s/")) {
                String name = link.select("template").first().text().trim();
                list.add(Vod.create().id(path).name(name).pic("").remarks("")); // vod_pic/vod_remarks 留空
            }
        }
        return Response.create().vods(list).string();
    }

    @Override
    public String detailContent(List<String> shareUrl) throws Exception {

        String html = net.get(URL + shareUrl.get(0), getHeader());
        String url = findByRegex("\"(https://cloud\\.189\\.cn/t/.*)\",", html, 1);
        String result = super.detailContent(List.of(url));
        return result;
    }

    // 老版 Util.findByRegex 复刻
    private static String findByRegex(String regex, String content, int group) {
        Matcher matcher = Pattern.compile(regex).matcher(content);
        return matcher.find() ? matcher.group(group) : "";
    }
}
