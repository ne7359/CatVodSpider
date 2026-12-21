package com.github.catvod.spider;

/*
 * 移植说明: 由老版 API (lushunming/AndroidCatVodSpider) 移植到新版 FongMi API;
 * AESEncryption 改 javax.crypto 类内复刻, Util.base64Decode/Json.parseSafe 改
 * java.util.Base64 + Gson。
 */

import android.content.Context;

import com.github.catvod.bean.Class;
import com.github.catvod.bean.Vod;
import com.github.catvod.crawler.Spider;
import com.github.catvod.utils.Response;
import com.github.catvod.utils.Util;
import com.google.gson.Gson;
import com.google.gson.JsonObject;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

public class W55Movie extends Spider {

    private static String siteUrl = "https://55flix.com";
    private static final String cateUrl = siteUrl + "/index.php/api/vod";
    private static String detailUrl = siteUrl + "/voddetail/";
    private static String playUrl = siteUrl + "/vodplay/";
    private static String searchUrl = siteUrl + "/vodsearch/page/1/wd/";

    private HashMap<String, String> getHeaders() {
        HashMap<String, String> headers = new HashMap<>();
        headers.put("User-Agent", Util.CHROME);
        return headers;
    }

    @Override
    public void init(Context context, String extend) throws Exception {
        super.init(context, extend);
        if (extend == null || extend.trim().isEmpty()) return;
        Document doc = Jsoup.parse(net.get(extend.trim()));
        String data = doc.select("#domainData").attr("data-info");
        String info = new String(Base64.getDecoder().decode(data), StandardCharsets.UTF_8);
        @SuppressWarnings("unchecked")
        Map<String, Object> json = new Gson().fromJson(info, Map.class);
        siteUrl = "https://" + json.get("site_main").toString();
        detailUrl = siteUrl + "/voddetail/";
        playUrl = siteUrl + "/vodplay/";
        searchUrl = siteUrl + "/vodsearch/page/1/wd/";
    }

    @Override
    public String homeContent(boolean filter) throws Exception {
        List<Vod> list = new ArrayList<>();
        List<Class> classes = new ArrayList<>();
        String[] typeIdList = {"/label/netflix", "/vodshow/1", "/vodshow/2", "/vodshow/124", "/vodshow/4", "/vodshow/3"};
        String[] typeNameList = {"Netflix", "电影", "连续剧", "福利", "动漫", "综艺"};
        for (int i = 0; i < typeNameList.length; i++) {
            classes.add(Class.create().id(typeIdList[i]).name(typeNameList[i]));
        }
        Document doc = Jsoup.parse(net.get(siteUrl, getHeaders()));
        for (Element element : doc.select("a.module-poster-item")) {
            try {
                String pic = element.select("img").attr("data-original");
                String url = element.attr("href");
                String name = element.attr("title");
                if (!pic.startsWith("http")) {
                    pic = siteUrl + pic;
                }
                String id = url.split("/")[2];
                list.add(Vod.create().id(id).name(name).pic(pic));
            } catch (Exception e) {
            }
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
        if (tid.startsWith("/label/")) {
            tid = tid + pg + ".html";
        } else {
            tid = tid + "--------" + pg + "---.html";
        }
        String target = siteUrl + tid;
        Document doc = Jsoup.parse(net.get(target, getHeaders()));
        for (Element element : doc.select("a.module-poster-item")) {
            try {
                String pic = element.select("img").attr("data-original");
                String url = element.attr("href");
                String name = element.attr("title");
                if (!pic.startsWith("http")) {
                    pic = siteUrl + pic;
                }
                String id = url.split("/")[2];
                list.add(Vod.create().id(id).name(name).pic(pic));
            } catch (Exception e) {
            }
        }
        int total = (Integer.parseInt(pg) + 1) * 20;
        return Response.create().vods(list)
                .page(Integer.parseInt(pg), Integer.parseInt(pg) + 1, 20, total)
                .string();
    }

    @Override
    public String detailContent(List<String> ids) throws Exception {
        Document doc = Jsoup.parse(net.get(detailUrl.concat(ids.get(0)), getHeaders()));
        String name = doc.select("h1").text();
        String pic = doc.select("img.ls-is-cached").attr("data-original");
        Elements desc = doc.select("div.module-info-tag-link");
        String year = desc.get(0).select("a").text();
        String area = desc.get(1).select("a").text();
        String tags = desc.get(2).select("a").text();
        String content = doc.select("meta[name=description]").attr("content");

        // 播放源
        Elements tabs = doc.select("div.module-tab-item");
        Elements list = doc.select("div.module-play-list-content");
        String PlayFrom = "";
        String PlayUrl = "";
        for (int i = 0; i < tabs.size(); i++) {
            String tabName = tabs.get(i).text();
            if (!"".equals(PlayFrom)) {
                PlayFrom = PlayFrom + "$$$" + tabName;
            } else {
                PlayFrom = PlayFrom + tabName;
            }
            Elements li = list.get(i).select("a");
            String liUrl = "";
            for (int i1 = 0; i1 < li.size(); i1++) {
                if (!"".equals(liUrl)) {
                    liUrl = liUrl + "#" + li.get(i1).text() + "$" + li.get(i1).attr("href").replace("/vodplay/", "");
                } else {
                    liUrl = liUrl + li.get(i1).text() + "$" + li.get(i1).attr("href").replace("/vodplay/", "");
                }
            }
            if (!"".equals(PlayUrl)) {
                PlayUrl = PlayUrl + "$$$" + liUrl;
            } else {
                PlayUrl = PlayUrl + liUrl;
            }
        }

        Vod vod = Vod.create()
                .id(ids.get(0))
                .pic(pic)
                .year(year)
                .area(area)
                .tag(tags)
                .content(content)
                .name(name)
                .playFrom(PlayFrom)
                .playUrl(PlayUrl);
        return Response.create().vod(vod).string();
    }

    @Override
    public String searchContent(String key, boolean quick) throws Exception {
        List<Vod> list = new ArrayList<>();
        Document doc = Jsoup.parse(net.get(searchUrl.concat(URLEncoder.encode(key, "UTF-8")).concat(".html"), getHeaders()));
        for (Element element : doc.select("a.public-list-exp")) {
            try {
                String pic = element.select("img").attr("data-src");
                String url = element.attr("href");
                String name = element.attr("title");
                if (!pic.startsWith("http")) {
                    pic = siteUrl + pic;
                }
                String id = url.split("/")[2];
                list.add(Vod.create().id(id).name(name).pic(pic));
            } catch (Exception e) {
            }
        }
        return Response.create().vods(list).string();
    }

    private static final String keyString = "a67e9a3a85049339";
    private static final String ivString = "86ad9b37cc9f5b9501b3cecc7dc6377c";

    @Override
    public String playerContent(String flag, String id, List<String> vipFlags) throws Exception {
        String target = playUrl.concat(id);
        Document doc = Jsoup.parse(net.get(target));
        String regex = "\"url\\\":\\\"(.*?)\\\",\\\"url_next\\\":\\\"(.*?)\\\"";
        Pattern pattern = Pattern.compile(regex);
        Matcher matcher = pattern.matcher(doc.html());
        String url = "";
        String url_next = "";
        if (matcher.find()) {
            url = matcher.group(1);
            url_next = matcher.group(2);
        }
        String encrytStr = url;
        // 加密
        String encrypt = aesEncrypt(encrytStr, keyString, ivString);
        String encodeURI = URLEncoder.encode(encrypt, "UTF-8");
        // 请求获取url
        String data = net.get("https://player.ddzyku.com:3653/get_url_v2?data=" + encodeURI);
        // 解密
        String decrypted = aesDecrypt(data, keyString, ivString);
        Gson gson = new Gson();
        JsonObject jsonObject = gson.fromJson(decrypted, JsonObject.class);
        JsonObject dataObject = jsonObject.getAsJsonObject("data");
        String url1 = "";
        // Ensure the field exists before accessing it
        if (dataObject != null && dataObject.has("url")) {
            url1 = dataObject.get("url").getAsString();
        } else {
            System.out.println("Invalid JSON format or missing 'url' field.");
        }
        return Response.create().url(url1).header(getHeaders()).string();
    }

    // ---- 老版 AESEncryption (AES/CBC/PKCS7Padding, iv 按 hex 解码) 类内复刻 ----
    // PKCS7 与 PKCS5 对 AES (16 字节块) 等价, Java 标准名用 PKCS5Padding。
    private static String aesEncrypt(String word, String keyString, String ivString) {
        try {
            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            cipher.init(Cipher.ENCRYPT_MODE,
                    new SecretKeySpec(keyString.getBytes(StandardCharsets.UTF_8), "AES"),
                    new IvParameterSpec(ivBytes(ivString)));
            byte[] encrypted = cipher.doFinal(word.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(encrypted);
        } catch (Exception e) {
            e.printStackTrace();
            return null;
        }
    }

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
}
