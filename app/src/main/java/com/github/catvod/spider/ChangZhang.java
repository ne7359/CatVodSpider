package com.github.catvod.spider;/*
 * @File     : changzhang.js
 * @Author   : jade
 * @Date     : 2024/2/2 16:02
 * @Email    : jadehh@1ive.com
 * @Software : Samples
 * @Desc     :
 * 移植说明: 由老版 API (lushunming/AndroidCatVodSpider) 移植到新版 FongMi API;
 * ProxyVideo 改实例 proxy(Map)+proxyUrl, AESEncryption 改 javax.crypto 类内复刻,
 * Notify 提示去掉 (新版无宿主 Toast 入口, 搜索逻辑不变)。
 */

import android.content.Context;

import com.github.catvod.bean.Class;
import com.github.catvod.bean.Vod;
import com.github.catvod.crawler.Spider;
import com.github.catvod.net.Net;
import com.github.catvod.net.NetOptions;
import com.github.catvod.utils.Response;
import com.github.catvod.utils.Util;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;

import org.json.JSONObject;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

import java.io.ByteArrayInputStream;
import java.math.BigInteger;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

public class ChangZhang extends Spider {

    private String siteUrl = "https://www.czys.pro";

    @Override
    public void init(Context context, String extend) throws Exception {
        super.init(context, extend);
        if (extend == null || extend.trim().isEmpty()) return;
        Document doc = Jsoup.parse(net.get(extend.trim()));
        String href = doc.select("h2 > a").attr("href");
        if (!href.isEmpty()) siteUrl = href;
    }

    private Map<String, String> getHeader() {
        Map<String, String> header = new HashMap<>();
        header.put("Cookie", "myannoun=1; Hm_lvt_0653ba1ead8a9aabff96252e70492497=2718862211; Hm_lvt_06341c948291d8e90aac72f9d64905b3=2718862211; Hm_lvt_07305e6f6305a01dd93218c7fe6bc9c3=2718862211; Hm_lpvt_07305e6f6305a01dd93218c7fe6bc9c3=2718867254; Hm_lpvt_06341c948291d8e90aac72f9d64905b3=2718867254; Hm_lpvt_0653ba1ead8a9aabff96252e70492497=2718867254");
        header.put("User-Agent", "Mozilla/5.0 (iPhone; CPU iPhone OS 16_3 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) CriOS/100.0.4896.77 Mobile/15E148 Safari/604.1");
        header.put("Connection", "keep-alive");
        URI uri = URI.create(siteUrl);
        header.put("Host", uri.getHost());
        header.put("Referer", siteUrl + "/");
        return header;
    }

    private Map<String, String> getIframeHeader(String url) {
        Map<String, String> header = new HashMap<>();
        header.put("Cookie", "myannoun=1; Hm_lvt_0653ba1ead8a9aabff96252e70492497=2718862211; Hm_lvt_06341c948291d8e90aac72f9d64905b3=2718862211; Hm_lvt_07305e6f6305a01dd93218c7fe6bc9c3=2718862211; Hm_lpvt_07305e6f6305a01dd93218c7fe6bc9c3=2718867254; Hm_lpvt_06341c948291d8e90aac72f9d64905b3=2718867254; Hm_lpvt_0653ba1ead8a9aabff96252e70492497=2718867254");
        header.put("User-Agent", Util.CHROME);
        header.put("Connection", "keep-alive");
        URI uri = URI.create(url);
        header.put("Host", uri.getHost());
        header.put("Sec-Fetch-Dest", "iframe");
        header.put("sec-fetch-mode", "navigate");
        header.put("Referer", siteUrl + "/");
        return header;
    }

    private Map<String, String> getVideoHeader(String url) {
        Map<String, String> header = new HashMap<>();
        header.put("Accept", "*/*");
        header.put("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8,zh-TW;q=0.7,de;q=0.6");
        header.put("Cache-Control", "no-cache");
        header.put("Connection", "keep-alive");
        header.put("Pragma", "no-cache");
        URI uri = URI.create(url);
        header.put("Host", uri.getHost());
        header.put("Sec-Fetch-Dest", "video");
        header.put("Sec-Fetch-Mode", "no-cors");
        header.put("Sec-Fetch-Site", "cross-site");
        header.put("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36");
        return header;
    }

    @Override
    public String homeContent(boolean filter) throws Exception {
        List<Vod> list = new ArrayList<>();
        List<Class> classes = new ArrayList<>();
        Document doc = Jsoup.parse(net.get(siteUrl));
        for (Element div : doc.select(".navlist > li ")) {
            classes.add(Class.create().id(div.select(" a").attr("href")).name(div.select(" a").text()));
        }
        getVods(list, doc);
        return Response.create().classes(classes).vods(list).string();
    }

    private void getVods(List<Vod> list, Document doc) {
        for (Element div : doc.select(".bt_img.mi_ne_kd > ul >li")) {
            String id = div.select(".dytit > a").attr("href");
            String name = div.select(".dytit > a").text();
            String pic = div.select("img").attr("data-original");
            if (pic.isEmpty()) pic = div.select("img").attr("src");
            String remark = div.select(".hdinfo > span").text();
            list.add(Vod.create().id(id).name(name).pic(pic).remarks(remark));
        }
    }

    @Override
    public String categoryContent(String tid, String pg, boolean filter, HashMap<String, String> extend) throws Exception {
        List<Vod> list = new ArrayList<>();
        String target = siteUrl + tid + "/page/" + pg;
        String html = net.get(target);
        Document doc = Jsoup.parse(html);
        getVods(list, doc);
        int total = Integer.MAX_VALUE;
        return Response.create().vods(list).page(Integer.parseInt(pg), total / 25 + 1, 25, total).string();
    }

    @Override
    public String detailContent(List<String> ids) throws Exception {
        Document doc = Jsoup.parse(net.get(ids.get(0), getHeader()));
        Elements sources = doc.select("div.paly_list_btn > a");
        StringBuilder vod_play_url = new StringBuilder();
        String vod_play_from = "厂长" + "$$$";
        for (int i = 0; i < sources.size(); i++) {
            String href = sources.get(i).attr("href");
            String text = sources.get(i).text();
            vod_play_url.append(text).append("$").append(href);
            boolean notLastEpisode = i < sources.size() - 1;
            vod_play_url.append(notLastEpisode ? "#" : "$$$");
        }
        String title = doc.select(" div.dytext.fl > div > h1").text();
        String classifyName = doc.select(".moviedteail_list > li:nth-child(1)  > a").text();
        String year = doc.select(".moviedteail_list > li:nth-child(3)  > a").text();
        String area = doc.select(".moviedteail_list > li:nth-child(2)  > a").text();
        String remark = doc.select(".yp_context").text();
        String vodPic = doc.select(" div.dyxingq > div > div.dyimg.fl > img").attr("src");
        String director = doc.select(".moviedteail_list > li:nth-child(6)  > a").text();
        String actor = doc.select(".moviedteail_list > li:nth-child(8)  > a").text();
        String brief = doc.select(".yp_context").text();
        Vod vod = Vod.create()
                .id(ids.get(0))
                .year(year)
                .name(title)
                .area(area)
                .actor(actor)
                .pic(vodPic)
                .remarks(remark)
                .content(brief)
                .director(director)
                .typeName(classifyName)
                .playFrom(vod_play_from)
                .playUrl(vod_play_url.toString());
        return Response.create().vod(vod).string();
    }

    @Override
    public String searchContent(String key, boolean quick) throws Exception {
        String searchUrl = siteUrl + "/daoyongjiekoshibushiyoubing?q=";
        String html = net.get(searchUrl + key);
        // 老版此处 Notify.show("厂长资源需要人机验证"), 新版无宿主提示入口, 去掉提示继续解析
        Document document = Jsoup.parse(html);
        List<Vod> list = new ArrayList<>();
        getVods(list, document);
        return Response.create().vods(list).string();
    }

    @Override
    public String playerContent(String flag, String id, List<String> vipFlags) throws Exception {
        String content = net.get(id, getHeader());
        Document document = Jsoup.parse(content);
        Elements iframe = document.select("iframe");
        if (!iframe.isEmpty()) {
            String videoContent = net.get(iframe.get(0).attr("src"), getIframeHeader(iframe.get(0).attr("src")));
            Matcher matcher2 = Pattern.compile("result_v2 =(.*?);").matcher(videoContent);
            String json2 = matcher2.find() ? matcher2.group(1) : "";
            JSONObject jsonObject = new JSONObject(json2);
            String encodedStr = jsonObject.getString("data");
            String realUrl = new String(new BigInteger(new StringBuilder(encodedStr).reverse().toString(), 16).toByteArray());
            String temp = decodeStr(realUrl);
            Map<String, String> header = getVideoHeader(temp);
            return Response.create().url(buildProxyUrl(temp, header)).string();
        } else {
            for (Element script : document.select("script")) {
                String scriptText = script.html();
                if (scriptText.contains("wp_nonce")) {
                    String reg = "var(.*?)=\"(.*?)\"";
                    Pattern pattern = Pattern.compile(reg);
                    Matcher matcher = pattern.matcher(scriptText);
                    if (matcher.find()) {
                        String data = matcher.group(2);
                        String result = dncry(data);
                        if (result == null) continue;
                        String regex = "url:.*?['\"](.*?)['\"]";
                        Pattern pattern1 = Pattern.compile(regex);
                        Matcher matcher1 = pattern1.matcher(result);
                        if (matcher1.find()) {
                            String playUrl = matcher1.group(0).replace("\"", "").replace("url:", "").trim();
                            return Response.create().url(playUrl).string();
                        }
                    }
                }
            }
        }
        return null;
    }

    String dncry(String data) {
        String kc8a64 = "336460fdcb76a597";
        String iv = "1234567890983456";
        return aesDecrypt(data, kc8a64, iv);
    }

    String decodeStr(String _0x267828) {
        int _0x5cd2b5 = (_0x267828.length() - 7) / 2;
        String _0x2191ed = _0x267828.substring(0, _0x5cd2b5);
        String _0x35a256 = _0x267828.substring(_0x5cd2b5 + 7);
        return _0x2191ed + _0x35a256;
    }

    // ---- 老版 AESEncryption.decrypt (AES/CBC/PKCS7Padding) 类内复刻 ----
    // 老实现把 iv 按 hex 解码: iv 为 32 位 hex 时得到 16 字节; 本站 iv 是 16 位
    // 原始字符串, hex 解码只剩 8 字节会抛异常返回 null, 故非 32 位时按 UTF-8 原样用。
    private static String aesDecrypt(String word, String keyString, String ivString) {
        try {
            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            cipher.init(Cipher.DECRYPT_MODE,
                    new SecretKeySpec(keyString.getBytes(StandardCharsets.UTF_8), "AES"),
                    new IvParameterSpec(ivBytes(ivString)));
            byte[] decrypted = cipher.doFinal(Base64.getDecoder().decode(word));
            return new String(decrypted, StandardCharsets.UTF_8);
        } catch (Exception e) {
            e.printStackTrace();
            return null;
        }
    }

    private static byte[] ivBytes(String ivString) {
        if (ivString.length() == 32) {
            byte[] data = new byte[16];
            for (int i = 0; i < 32; i += 2) {
                data[i / 2] = (byte) ((Character.digit(ivString.charAt(i), 16) << 4)
                        + Character.digit(ivString.charAt(i + 1), 16));
            }
            return data;
        }
        return ivString.getBytes(StandardCharsets.UTF_8);
    }

    // ---- 老版 ProxyVideo.buildCommonProxyUrl 改实例 proxy 模式 ----
    private String buildProxyUrl(String url, Map<String, String> headers) {
        return proxyUrl(Map.of("url", url, "header", new Gson().toJson(headers)));
    }

    @Override
    public Object[] proxy(Map<String, String> params) throws Exception {
        String url = params.get("url");
        if (url == null || url.isEmpty())
            return new Object[]{404, "text/plain; charset=utf-8", new ByteArrayInputStream(new byte[0])};
        Map<String, String> headers = new LinkedHashMap<>();
        String headerJson = params.get("header");
        if (headerJson != null && !headerJson.isEmpty()) {
            Map<String, String> parsed = new Gson().fromJson(headerJson,
                    TypeToken.getParameterized(Map.class, String.class, String.class).getType());
            if (parsed != null) headers.putAll(parsed);
        }
        if (params.containsKey("range")) headers.put("Range", params.get("range"));
        JsonObject options = new JsonObject();
        JsonObject headerObj = new JsonObject();
        headers.forEach(headerObj::addProperty);
        options.add("headers", headerObj);
        options.addProperty("timeout", 20000);
        CompletableFuture<Net.StreamResult> pending =
                net.requestStreamAsync(url, NetOptions.from(options.toString()));
        Net.StreamResult response;
        try {
            response = pending.get();
        } catch (InterruptedException e) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            throw e;
        }
        Map<String, String> respHeaders = new LinkedHashMap<>();
        response.headers.forEach((key, value) -> respHeaders.put(key,
                value instanceof List<?> values
                        ? values.stream().map(Object::toString).collect(Collectors.joining(", "))
                        : value.toString()));
        return new Object[]{response.code, response.contentType, response, respHeaders};
    }
}
