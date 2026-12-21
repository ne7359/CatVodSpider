package com.github.catvod.spider;


import com.github.catvod.bean.Class;
import com.github.catvod.bean.Filter;
import com.github.catvod.bean.Vod;
import com.github.catvod.crawler.Spider;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.utils.Crypto;
import com.github.catvod.utils.Response;
import com.google.gson.Gson;
import com.google.gson.JsonSyntaxException;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.annotations.SerializedName;
import com.google.gson.reflect.TypeToken;

import java.io.UnsupportedEncodingException;
import java.lang.reflect.Type;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * NG（原 lushunming/AndroidCatVodSpider 老版 API），移植到 FongMi 新版 API：
 * Result->Response、OkHttp.string(url,params,headers)->net.get(拼 query,headers)、
 * Util.MD5->Crypto.md5、ProxyVideo 通用代理->实例 proxy()+proxyUrl()。
 */
public class NG extends Spider {
    private final String FIND_VIDEO_VOD_LIST = "/api.php/provide/vod_list";
    private final String FIND_CLASSIFICATION = "/api.php/provide/home_nav";
    private final String VIDEO_DETAIL = "/api.php/provide/vod_detail";
    private final String SEARCH_SEARCH = "/api.php/provide/search_result";
    private final List<Class> classList = new ArrayList<>();
    private final LinkedHashMap<String, List<Filter>> filters = new LinkedHashMap<>();
    private final String COMMON_URL = base64Decode("aHR0cDovL3lzLmNoYW5nbWVuZ3l1bi5jb20=");

    private Map<String, String> getParams() {
        Map<String, String> hashMap = new HashMap<>();
        hashMap.put("devices", "android");
        hashMap.put("deviceModel", "ASUS_I003DD");
        hashMap.put("deviceBrand", "ASUS");
        hashMap.put("deviceVersion", "9");
        hashMap.put("deviceScreen", "2340*1080");
        hashMap.put("appVersionCode", "9");
        hashMap.put("appVersionName", "1.0.9");
        hashMap.put("time", String.valueOf(System.currentTimeMillis() / 1000));
        hashMap.put("imei", "");
        hashMap.put("app", "ylys");
        return hashMap;
    }

    public Map<String, String> getHeaders() {
        Map<String, String> headers = new HashMap<>();
        long currentTimeMillis = System.currentTimeMillis();
        headers.put("timeMillis", String.valueOf(currentTimeMillis));
        headers.put("sign", Crypto.md5(base64Decode("I3VCRnN6ZEVNMG9MMEpSbkA=") + currentTimeMillis));
        return headers;
    }

    @Override
    public String homeContent(boolean filter) {
        if (classList.isEmpty()) {
            String string = get(COMMON_URL + FIND_CLASSIFICATION, getParams(), getHeaders());

            JsonArray filterList = JsonParser.parseString(string).getAsJsonArray();
            for (int index = 0; index < filterList.size(); index++) {
                if (index == 0) continue;
                JsonObject obj = filterList.get(index).getAsJsonObject();
                int id = obj.get("id").getAsInt();
                String name = obj.get("name").getAsString();
                Class clazz = Class.create().id(String.valueOf(id)).name(name);
                classList.add(clazz);
            }
        }
        Map<String, String> params = new HashMap<>(getParams());
           /* for (String s : extend.keySet()) {
                params.put(s, URLEncoder.encode(extend.get(s), "UTF-8"));
            }*/
        params.put("page", "1");
        params.put("id", classList.get(0).getTypeId());
        String string = get(COMMON_URL + FIND_VIDEO_VOD_LIST, params, getHeaders());
        Type type = TypeToken.getParameterized(Rst.class, It.class).getType();
        Rst<It> resp = parseSafe(string, type);
        List<Vod> vodList = new ArrayList<>();
        if (resp != null && resp.isSuccess()) {
            for (It it : resp.getList()) {
                vodList.add(it.toVod());
            }
        } else {
            SpiderDebug.log("ng cate error: " + string);
        }
        return Response.create().classes(classList).vods(vodList).filters(filters).string();
    }

    @Override
    public String categoryContent(String tid, String pg, boolean filter, HashMap<String, String> extend) {
        try {
            Map<String, String> params = new HashMap<>(getParams());
           /* for (String s : extend.keySet()) {
                params.put(s, URLEncoder.encode(extend.get(s), "UTF-8"));
            }*/
            params.put("page", pg);
            params.put("id", tid);
            String string = get(COMMON_URL + FIND_VIDEO_VOD_LIST, params, getHeaders());
            Type type = TypeToken.getParameterized(Rst.class, It.class).getType();
            Rst<It> resp = parseSafe(string, type);
            List<Vod> vodList = new ArrayList<>();
            if (resp != null && resp.isSuccess()) {
                for (It it : resp.getList()) {
                    vodList.add(it.toVod());
                }
            } else {
                SpiderDebug.log("ng cate error: " + string);
            }

            return Response.create().vods(vodList).page(Integer.parseInt(pg), Integer.parseInt(pg) + 1, vodList.size(), Integer.MAX_VALUE).string();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }

    }

    @Override
    public String detailContent(List<String> ids) {
        Map<String, String> map = new HashMap<>(getParams());
        map.put("id", ids.get(0));
        String string = get(COMMON_URL + VIDEO_DETAIL, map, getHeaders());
        Type type = TypeToken.getParameterized(Rst.class, Dt.class).getType();
        Rst<Dt> dt = parseSafe(string, type);
        if (!dt.isSuccess()) {
            SpiderDebug.log("ng detail err: " + dt.getMsg());
            return Response.notify(dt.getMsg());
        }
        return Response.create().vod(dt.data.toVod()).string();
    }

    @Override
    public String playerContent(String flag, String id, List<String> vipFlags) {
        String string = net.get(id);
        Type type = TypeToken.getParameterized(Rst.class, PlayRst.class).getType();
        Rst<PlayRst> rst = parseSafe(string, type);
        if (!rst.isSuccess()) {
            SpiderDebug.log("play err: " + rst.getMsg());
            return Response.notify(rst.getMsg());
        }
        Map<String, String> filter = new HashMap<>();

        for (String s : rst.getData().getHeader().keySet()) {
            if (s.equals("User-Agent")) {
                filter.put(s, rst.getData().getHeader().get(s));
            }
        }

        Map<String, String> proxyParams = new HashMap<>();
        proxyParams.put("url", rst.getData().getUrl());
        if (filter.containsKey("User-Agent")) proxyParams.put("ua", filter.get("User-Agent"));
        return Response.create().url(proxyUrl(proxyParams)).string();

    }

    @Override
    public String searchContent(String key, boolean quick) throws UnsupportedEncodingException {
        Map<String, String> params = new HashMap<>(getParams());
        params.put("video_name", URLEncoder.encode(key, "UTF-8"));
        String string = get(COMMON_URL + SEARCH_SEARCH, params, getHeaders());
        Type type = TypeToken.getParameterized(Rst.class, TypeToken.getParameterized(List.class, SearchRst.class).getType()).getType();
        Rst<List<SearchRst>> rst = parseSafe(string, type);
        if (!rst.isSuccess()) {
            SpiderDebug.log("ng search error: " + rst.getMsg());
            return Response.notify(rst.getMsg());
        }
        return Response.create().vods(rst.getData().get(0).toVodList()).string();

    }

    public static class Rst<T> {
        private int code;
        private String msg;
        private String limit;
        private int pagecount;
        private int total;
        private List<T> list;
        private T data;

        public boolean isSuccess() {
            return code == 1;
        }

        public int getCode() {
            return code;
        }

        public void setCode(int code) {
            this.code = code;
        }

        public String getMsg() {
            return msg;
        }

        public void setMsg(String msg) {
            this.msg = msg;
        }

        public String getLimit() {
            return limit;
        }

        public void setLimit(String limit) {
            this.limit = limit;
        }

        public int getPagecount() {
            return pagecount;
        }

        public void setPagecount(int pagecount) {
            this.pagecount = pagecount;
        }

        public int getTotal() {
            return total;
        }

        public void setTotal(int total) {
            this.total = total;
        }

        public List<T> getList() {
            return list;
        }

        public void setList(List<T> list) {
            this.list = list;
        }

        public T getData() {
            return data;
        }

        public void setData(T data) {
            this.data = data;
        }
    }

    public static class It {
        private int id;
        private String img;
        private String name;
        private String score;
        private String msg;

        public Vod toVod() {
            return Vod.create().id(String.valueOf(id)).name(name).remarks(score).pic(img);
        }
    }

    public static class Dt {
        private String name;
        private String year;
        private String score;
        private int hits;
        private String type;
        private String img;
        private String info;
        @SerializedName("total_count")
        private int totalCount;
        @SerializedName("player_info")
        private List<DtIt> playerInfo;

        public Vod toVod() {
            Vod vod = Vod.create().id(name + score).name(name).pic(img).tag(type).remarks(year).content(info);

            StringBuilder playFrom = new StringBuilder();
            StringBuilder playUrl = new StringBuilder();

            for (DtIt info : playerInfo) {
                playFrom.append(info.getShow()).append("$$$");
                for (VtInfo vtInfo : info.getVideoInfo()) {

                    playUrl.append(vtInfo.getName()).append("$").append(vtInfo.getUrl().get(0));
                    playUrl.append("#");

                }
                playUrl.append("$$$");
            }

            vod.playFrom(playFrom.toString());
            vod.playUrl(playUrl.toString());
            return vod;
        }
    }

    public static class DtIt {
        private int id;
        private String from;
        private String show;
        @SerializedName("url_count")
        private int urlCount;
        @SerializedName("video_info")
        private List<VtInfo> videoInfo;

        public int getId() {
            return id;
        }

        public void setId(int id) {
            this.id = id;
        }

        public String getFrom() {
            return from;
        }

        public void setFrom(String from) {
            this.from = from;
        }

        public String getShow() {
            return show;
        }

        public void setShow(String show) {
            this.show = show;
        }

        public int getUrlCount() {
            return urlCount;
        }

        public void setUrlCount(int urlCount) {
            this.urlCount = urlCount;
        }

        public List<VtInfo> getVideoInfo() {
            return videoInfo;
        }

        public void setVideoInfo(List<VtInfo> videoInfo) {
            this.videoInfo = videoInfo;
        }
    }

    public static class VtInfo {
        private int id;
        private String name;
        private String pic;
        private List<String> url;

        public int getId() {
            return id;
        }

        public void setId(int id) {
            this.id = id;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public String getPic() {
            return pic;
        }

        public void setPic(String pic) {
            this.pic = pic;
        }

        public List<String> getUrl() {
            return url;
        }

        public void setUrl(List<String> url) {
            this.url = url;
        }
    }

    public static class PlayRst {
        private String url;
        private Map<String, String> header;

        public String getUrl() {
            return url;
        }

        public void setUrl(String url) {
            this.url = url;
        }

        public Map<String, String> getHeader() {
            return header;
        }

        public void setHeader(Map<String, String> header) {
            this.header = header;
        }
    }

    public static class SearchRst {
        private int id;
        private String name;
        private List<SearchRstItem> data;

        public List<Vod> toVodList() {
            List<Vod> list = new ArrayList<>();
            for (SearchRstItem datum : data) {
                list.add(datum.toVOd());
            }
            return list;
        }
    }

    public static class SearchRstItem {
        private int id;
        private int type;
        @SerializedName("video_name")
        private String videoName;
        private String qingxidu;
        private String img;
        private String director;
        @SerializedName("main_actor")
        private String mainActor;
        private String category;

        public Vod toVOd() {
            return Vod.create().id(String.valueOf(id)).tag(qingxidu).pic(img)
                    .remarks(category).name(videoName).actor(mainActor);
        }
    }

    // 老版 OkHttp.string(url, params, headers)：GET + query 参数
    private String get(String url, Map<String, String> params, Map<String, String> headers) {
        StringBuilder sb = new StringBuilder(url);
        boolean first = !url.contains("?");
        for (Map.Entry<String, String> e : params.entrySet()) {
            sb.append(first ? '?' : '&');
            first = false;
            try {
                sb.append(URLEncoder.encode(e.getKey(), "UTF-8")).append('=')
                        .append(URLEncoder.encode(e.getValue() == null ? "" : e.getValue(), "UTF-8"));
            } catch (UnsupportedEncodingException ex) {
                throw new RuntimeException(ex);
            }
        }
        return net.get(sb.toString(), headers);
    }

    // 老版 Json.parseSafe
    private static <T> T parseSafe(String json, Type type) {
        try {
            return new Gson().fromJson(json, type);
        } catch (JsonSyntaxException e) {
            SpiderDebug.log("json parse error: " + e.getMessage() + "\n " + json);
            return null;
        }
    }

    // 老版 Util.base64Decode
    private static String base64Decode(String s) {
        return new String(java.util.Base64.getDecoder().decode(s), java.nio.charset.Charset.defaultCharset());
    }

    // 老版 ProxyVideo.buildCommonProxyUrl 的新版等价：带 UA 转发播放地址
    @Override
    public Object[] proxy(Map<String, String> params) throws Exception {
        String url = params.get("url");
        if (url == null || url.isEmpty()) return null;
        okhttp3.Request.Builder builder = new okhttp3.Request.Builder().url(url);
        if (params.containsKey("ua")) builder.header("User-Agent", params.get("ua"));
        okhttp3.Response response = new okhttp3.OkHttpClient().newCall(builder.build()).execute();
        Map<String, String> respHeaders = new HashMap<>();
        for (String key : response.headers().names()) respHeaders.put(key, response.headers().get(key));
        String contentType = response.header("Content-Type");
        return new Object[]{response.code(), contentType,
                response.body() == null ? null : response.body().byteStream(), respHeaders};
    }
}
