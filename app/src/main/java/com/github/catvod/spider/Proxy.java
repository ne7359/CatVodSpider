package com.github.catvod.spider;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * 上游 FongMi/CatVodSpider 原有的 Proxy，恢复版。
 * 这是静态入口，不继承 Spider：App 用 proxy?do=ck 探活，
 * 返回 "ok" 表示本地代理服务正常。
 * 黑料不打烊的封面解密不走这里，走 HeiLiao 自己的实例 proxy 方法。
 */
public class Proxy {

    public static Object[] proxy(Map<String, String> params) {
        if (params != null && "ck".equals(params.get("do"))) {
            return new Object[]{200, "text/plain; charset=utf-8",
                    new ByteArrayInputStream("ok".getBytes(StandardCharsets.UTF_8))};
        }
        return null;
    }
}
