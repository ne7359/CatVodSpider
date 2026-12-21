package com.github.catvod.spider;

// 移植说明: 由老版 API (lushunming/AndroidCatVodSpider) 移植到新版 FongMi API, 逻辑保持不变。

import com.github.catvod.utils.Response;
import com.github.catvod.bean.Vod;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.utils.Util;

import org.json.JSONArray;
import org.json.JSONObject;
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

/**
 * @author zhixc
 */
public class QiLeSo extends Cloud {

    private final String URL = "https://www.qileso.com/";

    private Map<String, String> getHeader() {
        Map<String, String> header = new HashMap<>();
        header.put("User-Agent", Util.CHROME);
        return header;
    }

    @Override
    public String detailContent(List<String> shareUrl) throws Exception {
        SpiderDebug.log("qileso detail args:" + new com.google.gson.Gson().toJson(shareUrl));

        String html = net.get(shareUrl.get(0), getHeader());
        Document doc = Jsoup.parse(html);
        Element elements = doc.selectFirst("#body > div > div.thread-body > div.thread-content.message.break-all > p > a");
        SpiderDebug.log("qileso detail shareurl:" + elements.attr("href"));


        String result = super.detailContent(List.of(elements.attr("href")));
        SpiderDebug.log("qileso detail:" + result);
        return result;
    }

    @Override
    public String searchContent(String key, boolean quick) throws Exception {
        String url = URL + "?s=" + URLEncoder.encode(key, Charset.defaultCharset().name());

        String html = net.get(url, getHeader());
        Document doc = Jsoup.parse(html);
        List<Vod> list = new ArrayList<>();

        Elements elements = doc.select(" ul.list-group > li.list-group-item > div.subject > h2 > a");
        for (Element element : elements) {
            String id = element.attr("href");
            String name = element.text();
            list.add(Vod.create().id(id).name(name).pic(""));
        }

        SpiderDebug.log("qileso searchContent:" + Response.create().vods(list).string());

        return Response.create().vods(list).string();
    }
}
