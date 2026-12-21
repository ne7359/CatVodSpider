package com.github.catvod.spider;

import android.content.Context;

import com.github.catvod.crawler.Spider;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.utils.Crypto;
import com.github.catvod.utils.Json;
import com.github.catvod.utils.Path;
import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * @author ColaMint & Adam & FongMi
 * 移植说明（老版 API -> 新版 FongMi API）：接口与标记文件机制保持老签名；
 * commons-lang3 的 ImmutablePair/StringUtils 改类内实现，Util.MD5->Crypto.md5，
 * Json.toJson->Gson，Json.safeObject(String)->Json.safeObject(Json.parse(...))，
 * OkHttp.string->Spider.net.get；Pan123Api/TianyiApi 由其他组移植到同包，直接引用。
 */
public class Cloud extends Spider {

    // 老版 Util.patternQuark / patternUC，新版 Util 无此常量，类内复刻
    private static final String PATTERN_QUARK = "(https:\\/\\/pan\\.quark\\.cn\\/s\\/[^\\\"]+)";
    private static final String PATTERN_UC = "(https:\\/\\/drive\\.uc\\.cn\\/s\\/[^\\\"]+)";

    private Quark quark = null;
    /*   private Ali ali = null;*/
    private UC uc = null;
    private TianYi tianYi = null;
    private YiDongYun yiDongYun = null;
    private BaiDuPan baiDuPan = null;
    private Pan123 pan123 = null;
    private static final Map<String, Pair<List<String>, List<String>>> resultMap = new HashMap<>();
    private boolean isQuarkInit = true; // 新版默认自动初始化, 不再依赖标记文件
    private boolean isAliInit = false;
    private boolean isUCInit = true; // 新版默认自动初始化, 不再依赖标记文件
    private boolean isUCTokenInit = true; // 新版默认自动初始化, 不再依赖标记文件
    private boolean isTianYiInit = true; // 新版默认自动初始化, 不再依赖标记文件
    private boolean isYiDongYunInit = true; // 新版默认自动初始化, 不再依赖标记文件
    private boolean isBaiDuPanInit = true; // 新版默认自动初始化, 不再依赖标记文件
    private boolean isPan123Init = true; // 新版默认自动初始化, 不再依赖标记文件

    /** 老版 ImmutablePair 的类内替代。 */
    private static class Pair<L, R> {
        final L left;
        final R right;

        Pair(L left, R right) {
            this.left = left;
            this.right = right;
        }
    }

    /**
     * 各网盘初始化做失败隔离：任一网盘（或本地配置读取）初始化失败时，
     * 只记录日志并跳过该网盘，不向上抛出异常，避免影响宿主类（如 Wogg）的初始化。
     */
    @Override
    public void init(Context context, String extend) throws Exception {
        initCloud(context, extend);
    }

    /**
     * 子类初始化的统一入口：子类应使用本方法替代直接调用 super.init(context, extend)，
     * 保证网盘初始化出现任何异常都不会中断子类自身的初始化。
     */
    protected void initCloud(Context context, String extend) {
        try {
            initProviders(context, extend);
        } catch (Exception e) {
            SpiderDebug.log("Cloud 网盘初始化失败，已跳过：" + e);
        }
    }

    /**
     * 从 extend.site 列表中探测可用站点，返回第一个包含关键字的站点；探测失败返回 null，调用方保留默认站点。
     */
    protected String pickSite(String extend, String keyword) {
        try {
            JsonObject ext = safeObject(extend);
            if (!ext.has("site") || !ext.get("site").isJsonArray()) return null;
            for (JsonElement element : ext.getAsJsonArray("site")) {
                try {
                    String site = element.getAsString();
                    if (net.get(site).contains(keyword)) return site;
                } catch (Exception e) {
                    SpiderDebug.log("站点探测失败：" + element + "，" + e);
                }
            }
        } catch (Exception e) {
            SpiderDebug.log("解析站点列表失败：" + e);
        }
        return null;
    }

    /**
     * 解析 extend.site 指向的跳转页，返回选中元素中第一个包含关键字的链接；失败返回 null。
     */
    protected String resolveSiteLink(String extend, String selector, String keyword) {
        try {
            JsonObject ext = safeObject(extend);
            if (!ext.has("site")) return null;
            String html = net.get(ext.get("site").getAsString());
            for (Element element : Jsoup.parse(html).select(selector)) {
                if (element.text().contains(keyword)) return element.attr("href");
            }
        } catch (Exception e) {
            SpiderDebug.log("站点跳转解析失败：" + e);
        }
        return null;
    }

    private void initProviders(Context context, String extend) {
        try {
            getConfigFileState();
        } catch (Exception e) {
            SpiderDebug.log("Cloud 读取本地配置状态失败：" + e);
        }
        JsonObject ext = isAllBlank(extend) ? new JsonObject() : safeObject(extend);
        if (isQuarkInit) {
            try {
                Quark instance = new Quark();
                instance.init(context, ext.has("cookie") ? ext.get("cookie").getAsString() : "");
                instance.siteKey = siteKey;
                quark = instance;
                QuarkApi.get().setProxyUrlBuilder(this::proxyUrl);
            } catch (Exception e) {
                quark = null;
                logInitError("quark", e);
            }
        }
        /* if (isAliInit) {
            ali = new Ali();
            ali.init(ext.has("token") ? ext.get("token").getAsString() : "");
        }*/
        if (isUCInit && isUCTokenInit) {
            try {
                UC instance = new UC();
                instance.init(context, ext.has("uccookie") ? ext.get("uccookie").getAsString() : "");
                instance.siteKey = siteKey;
                uc = instance;
                UCApi.get().setProxyUrlBuilder(this::proxyUrl);
            } catch (Exception e) {
                uc = null;
                logInitError("uc", e);
            }
        }
        if (isTianYiInit) {
            try {
                TianYi instance = new TianYi();
                instance.init(context, ext.has("tianyicookie") ? ext.get("tianyicookie").getAsString() : "");
                instance.siteKey = siteKey;
                tianYi = instance;
            } catch (Exception e) {
                tianYi = null;
                logInitError("tianyi", e);
            }
        }
        if (isYiDongYunInit) {
            try {
                YiDongYun instance = new YiDongYun();
                instance.init(context, "");
                instance.siteKey = siteKey;
                yiDongYun = instance;
            } catch (Exception e) {
                yiDongYun = null;
                logInitError("yidongyun", e);
            }
        }
        if (isBaiDuPanInit) {
            try {
                BaiDuPan instance = new BaiDuPan();
                instance.init(context, "");
                instance.siteKey = siteKey;
                baiDuPan = instance;
            } catch (Exception e) {
                baiDuPan = null;
                logInitError("baidupan", e);
            }
        }
        if (isPan123Init) {
            try {
                Pan123 instance = new Pan123();
                instance.init(context, "");
                instance.siteKey = siteKey;
                pan123 = instance;
            } catch (Exception e) {
                pan123 = null;
                logInitError("pan123", e);
            }
        }
    }

    //网盘初始化失败仅记录日志，不中断其它网盘及宿主类的初始化
    private void logInitError(String name, Exception e) {
        SpiderDebug.log("Cloud " + name + " 初始化失败，已跳过：" + e);
    }

    //获取配置文件状态
    private void getConfigFileState() {
        File[] files = Path.tv().listFiles(file -> file.getName().startsWith("."));
        if (files != null) {
            for (File file : files) {
                if (file.getName().equals(".quark")) {
                    isQuarkInit = true;
                }
                if (file.getName().equals(".ali")) {
                    isAliInit = true;
                }
                if (file.getName().equals(".uc")) {
                    isUCInit = true;
                }
                if (file.getName().equals(".uctoken")) {
                    isUCTokenInit = true;
                }
                if (file.getName().equals(".tianyi")) {
                    isTianYiInit = true;
                }
                if (file.getName().equals(".yun139")) {
                    isYiDongYunInit = true;
                }
                if (file.getName().equals(".bd")) {
                    isBaiDuPanInit = true;
                }
                if (file.getName().equals(".pan123")) {
                    isPan123Init = true;
                }
            }
        }
    }

    @Override
    public String detailContent(List<String> shareUrl) throws Exception {
        SpiderDebug.log("cloud detailContent shareUrl：" + new Gson().toJson(shareUrl));

       /* if (shareUrl.get(0).matches(Util.patternAli)) {
            return ali.detailContent(shareUrl);
        } else */
        if (shareUrl.get(0).matches(PATTERN_QUARK) && quark != null) {
            return quark.detailContent(shareUrl);
        } else if (shareUrl.get(0).matches(PATTERN_UC) && uc != null) {
            return uc.detailContent(shareUrl);
        } else if (shareUrl.get(0).contains(TianyiApi.URL_CONTAIN) && tianYi != null) {
            return tianYi.detailContent(shareUrl);
        } else if (shareUrl.get(0).contains(YiDongYun.URL_START) && yiDongYun != null) {
            return yiDongYun.detailContent(shareUrl);
        } else if (shareUrl.get(0).contains(BaiDuPan.URL_START) && baiDuPan != null) {
            return baiDuPan.detailContent(shareUrl);
        } else if (shareUrl.get(0).matches(Pan123Api.regex) && pan123 != null) {
            SpiderDebug.log("Pan123Api shareUrl：" + new Gson().toJson(shareUrl));
            return pan123.detailContent(shareUrl);
        }
        return null;
    }

    @Override
    public String playerContent(String flag, String id, List<String> vipFlags) throws Exception {
        if (flag != null && flag.contains("网盘链接")) {
            return com.github.catvod.utils.Response.create().url(id).parse().string();
        }
        SpiderDebug.log("cloud playerContent flag：" + flag + " id：" + id);

        if (flag.contains("quark") && quark != null) {
            return quark.playerContent(flag, id, vipFlags);
        } else if (flag.contains("uc") && uc != null) {
            return uc.playerContent(flag, id, vipFlags);
        } else if (flag.contains("天意") && tianYi != null) {
            return tianYi.playerContent(flag, id, vipFlags);
        } else if (flag.contains("移动") && yiDongYun != null) {
            return yiDongYun.playerContent(flag, id, vipFlags);
        }/* else {
            return ali.playerContent(flag, id, vipFlags);
        }*/ else if (flag.contains("BD") && baiDuPan != null) {
            return baiDuPan.playerContent(flag, id, vipFlags);
        } else if (flag.contains("pan123") && pan123 != null) {
            return pan123.playerContent(flag, id, vipFlags);
        }/*else {
            return ali.playerContent(flag, id, vipFlags);
        }*/
        return null;
    }

    protected String detailContentVodPlayFrom(List<String> shareLinks) {
        Pair<List<String>, List<String>> pairs = resultMap.get(Crypto.md5(new Gson().toJson(shareLinks)));
        if (pairs != null && pairs.left != null && !pairs.left.isEmpty()) {
            return String.join("$$$", pairs.right);
        }

        getPlayFromAndUrl(shareLinks);
        pairs = resultMap.get(Crypto.md5(new Gson().toJson(shareLinks)));
        if (pairs != null && pairs.left != null && !pairs.left.isEmpty()) {
            return String.join("$$$", pairs.right);
        }
        return shareLinks.isEmpty() ? "" : "网盘链接";
    }

    protected String detailContentVodPlayUrl(List<String> shareLinks) throws ExecutionException, InterruptedException {
        Pair<List<String>, List<String>> pairs = resultMap.get(Crypto.md5(new Gson().toJson(shareLinks)));
        if (pairs != null && pairs.left != null && !pairs.left.isEmpty()) {
            return String.join("$$$", pairs.left);
        }

        getPlayFromAndUrl(shareLinks);
        pairs = resultMap.get(Crypto.md5(new Gson().toJson(shareLinks)));
        if (pairs != null && pairs.left != null && !pairs.left.isEmpty()) {
            return String.join("$$$", pairs.left);
        }
        // 网盘解析失败兜底: 把分享链接本身作为选集返回, 避免详情为空
        List<String> fallback = new ArrayList<>();
        for (int i = 0; i < shareLinks.size(); i++) fallback.add("链接" + (i + 1) + "$" + shareLinks.get(i));
        return String.join("#", fallback);
    }

    //同時获取from 和url ，放入缓存，只要一个函数执行就行，避免重复执行
    private void getPlayFromAndUrl(List<String> shareLinks) {
        ExecutorService service = Executors.newFixedThreadPool(4);
        try {  //首先清空缓存，避免太多缓存
            resultMap.clear();
            List<String> urls = new ArrayList<>();
            List<String> froms = new ArrayList<>();
            Map<String, String> map = new ConcurrentHashMap<>(shareLinks.size());

            CountDownLatch latch = new CountDownLatch(shareLinks.size());
            int i = 0;
            for (String shareLink : shareLinks) {
                int finalI = ++i;
                service.submit(() -> {
                    try {
                        String url = "";
                        String from = "";
                        if (shareLink.matches(PATTERN_UC) && uc != null) {
                            url = uc.detailContentVodPlayUrl(List.of(shareLink));
                            from = uc.detailContentVodPlayFrom(List.of(shareLink), finalI);
                        } else if (shareLink.matches(PATTERN_QUARK) && quark != null) {
                            url = quark.detailContentVodPlayUrl(List.of(shareLink));
                            from = quark.detailContentVodPlayFrom(List.of(shareLink), finalI);
                        }/* else if (shareLink.matches(Util.patternAli)) {
                urls.add(ali.detailContentVodPlayUrl(List.of(shareLink)));
            } */ else if (shareLink.contains(TianyiApi.URL_CONTAIN) && tianYi != null) {
                            url = tianYi.detailContentVodPlayUrl(List.of(shareLink));
                            from = tianYi.detailContentVodPlayFrom(List.of(shareLink), finalI);
                        } else if (shareLink.contains(YiDongYun.URL_START) && yiDongYun != null) {
                            url = yiDongYun.detailContentVodPlayUrl(List.of(shareLink));
                            from = yiDongYun.detailContentVodPlayFrom(List.of(shareLink), finalI);
                        } else if (shareLink.contains(BaiDuPan.URL_START) && baiDuPan != null) {
                            url = baiDuPan.detailContentVodPlayUrl(List.of(shareLink));
                            from = baiDuPan.detailContentVodPlayFrom(List.of(shareLink), finalI);
                        } else if (shareLink.matches(Pan123Api.regex) && pan123 != null) {
                            url = pan123.detailContentVodPlayUrl(List.of(shareLink));
                            from = pan123.detailContentVodPlayFrom(List.of(shareLink), finalI);
                        }
                        //只有连接不为空才放入进去
                        if (url != null && !url.isBlank()) {
                            map.put(url, from);
                        }
                    } catch (Exception e) {
                        // 老版未捕获时 latch 不计数会挂死；此处记录并跳过该链接
                        SpiderDebug.log("Cloud 解析分享链接失败：" + shareLink + "，" + e);
                    } finally {
                        latch.countDown();
                    }
                });
            }

            latch.await();
            for (Map.Entry<String, String> entry : map.entrySet()) {
                String k = entry.getKey();
                String v = entry.getValue();
                urls.add(k);
                froms.add(v);
            }

            resultMap.put(Crypto.md5(new Gson().toJson(shareLinks)), new Pair<>(urls, froms));

            SpiderDebug.log("---urls：" + new Gson().toJson(urls));
            SpiderDebug.log("---froms：" + new Gson().toJson(froms));
        } catch (Exception e) {
            SpiderDebug.log("获取异步结果出错：" + e);
        } finally {
            service.shutdown();
        }
    }

    private static JsonObject safeObject(String json) {
        JsonObject obj = Json.safeObject(Json.parse(json == null ? "" : json));
        return obj == null ? new JsonObject() : obj;
    }

    private static boolean isAllBlank(String s) {
        return s == null || s.isBlank();
    }

    /**
     * 播放代理分发: 宿主调用的是站点(Cloud 子类)的 proxy, 按 pan 参数转发到对应网盘 Provider。
     * 子类自有 proxy(如 Ddrk 封面/视频转发)会覆盖本方法, 不受影响。
     */
    @Override
    public Object[] proxy(Map<String, String> params) throws Exception {
        String pan = params.getOrDefault("pan", "");
        switch (pan) {
            case "quark": if (quark != null) return quark.proxy(params); break;
            case "uc": if (uc != null) return uc.proxy(params); break;
            case "tianyi": if (tianYi != null) return tianYi.proxy(params); break;
            case "yun139": if (yiDongYun != null) return yiDongYun.proxy(params); break;
            case "bd": if (baiDuPan != null) return baiDuPan.proxy(params); break;
            case "pan123": if (pan123 != null) return pan123.proxy(params); break;
            default:
                // 无 pan 标记的通用 url+header 转发, 任一已初始化 Provider 的 proxy 均可处理
                if (params.containsKey("url")) {
                    if (tianYi != null) return tianYi.proxy(params);
                    if (yiDongYun != null) return yiDongYun.proxy(params);
                    if (pan123 != null) return pan123.proxy(params);
                    if (baiDuPan != null) return baiDuPan.proxy(params);
                }
        }
        return new Object[0];
    }
}
