package com.github.catvod.spider;

import android.content.Context;

import com.github.catvod.bean.Class;
import com.github.catvod.bean.Vod;
import com.github.catvod.crawler.Spider;
import com.github.catvod.utils.Response;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/**
 * Introduce（原 lushunming/AndroidCatVodSpider 老版 API），移植到 FongMi 新版 API。
 *
 * 保留：8 个分类（UC/quark/天翼/移动/百度/pan123/代理服务/Cookie状态）、
 * 首页三条公告、每个分类下的设置/删除条目、详情页占位条目与测试流播放地址。
 *
 * 去掉（新版 API 无对应宿主功能，com.github.catvod.api 包、CookieStatus、
 * Launcher、Notify 均不存在）：各网盘的扫码/登录设置流程（UCTokenHandler、
 * UCApi、QuarkApi、TianYiHandler、YunTokenHandler、BaiDuYunHandler、
 * Pan123Handler）、删除缓存、删除代理服务文件、Cookie 状态检测与弹窗提示。
 * 点击这些条目时详情页 content 会说明新版暂不支持，网盘 Cookie 请按
 * 新版 Cloud 的 ext 配置方式填写。
 */
public class Introduce extends Spider {

    private static final String PIC = "https://androidcatvodspider.netlify.app/wechat.png";
    private static final String TEST_STREAM = "https://test-streams.mux.dev/x36xhzz/url_6/193039199_mp4_h264_aac_hq_7.m3u8";

    @Override
    public void init(Context context, String extend) throws Exception {
        super.init(context, extend);
    }

    @Override
    public String homeContent(boolean filter) throws Exception {
        List<Class> classes = new ArrayList<>();
        classes.add(Class.create().id("1").name("UC"));
        classes.add(Class.create().id("2").name("quark"));
        classes.add(Class.create().id("3").name("天翼"));
        classes.add(Class.create().id("4").name("移动"));
        classes.add(Class.create().id("5").name("百度"));
        classes.add(Class.create().id("6").name("pan123"));
        classes.add(Class.create().id("7").name("代理服务"));
        classes.add(Class.create().id("8").name("Cookie状态"));
        List<Vod> list = new ArrayList<>();
        list.add(Vod.create().id(PIC).name("关注公众号").pic(PIC));
        list.add(Vod.create().id(PIC).name("本接口不收费，请不要付费，谢谢！").pic(PIC));
        list.add(Vod.create().id(PIC).name("2025-04-14 11:00").pic(PIC));
        return Response.create().classes(classes).vods(list).string();
    }

    @Override
    public String categoryContent(String tid, String pg, boolean filter, HashMap<String, String> extend) {
        List<Vod> vodList = new ArrayList<>();
        //UC
        if (tid.equals("1")) {
            vodList.add(Vod.create().id("UCCookie").name("点击设置cookie").pic(PIC));
            vodList.add(Vod.create().id("UCToken").name("点击设置Token").pic(PIC));
            vodList.add(Vod.create().id("UCClean").name("点击删除").pic(PIC));
        }
        if (tid.equals("2")) {
            vodList.add(Vod.create().id("QuarkCookie").name("点击设置Cookie").pic(PIC));
            vodList.add(Vod.create().id("QuarkClean").name("点击删除").pic(PIC));
        }
        if (tid.equals("3")) {
            vodList.add(Vod.create().id("TianYi").name("点击设置账号").pic(PIC));
            vodList.add(Vod.create().id("TianYiClean").name("点击删除").pic(PIC));
        }
        if (tid.equals("4")) {
            vodList.add(Vod.create().id("YiDongCookie").name("点击设置Cookie").pic(PIC));
            vodList.add(Vod.create().id("YiDongClean").name("点击删除").pic(PIC));
        }
        if (tid.equals("5")) {
            vodList.add(Vod.create().id("BDCookie").name("点击设置百度").pic(PIC));
            vodList.add(Vod.create().id("BDClean").name("点击删除").pic(PIC));
        }
        if (tid.equals("6")) {
            vodList.add(Vod.create().id("Pan123Cookie").name("点击设置pan123").pic(PIC));
            vodList.add(Vod.create().id("Pan123Clean").name("点击删除").pic(PIC));
        }
        if (tid.equals("7")) {
            vodList.add(Vod.create().id("删除代理服务文件").name("删除代理服务文件").pic(PIC));
        }
        if (tid.equals("8")) {
            // 老版这里用 CookieStatus.check 显示各网盘登录状态，新版无此功能
            vodList.add(Vod.create().id("Status_uc").name("UC：新版暂不支持查看").pic(PIC));
            vodList.add(Vod.create().id("Status_quark").name("夸克：新版暂不支持查看").pic(PIC));
            vodList.add(Vod.create().id("Status_tianyi").name("天翼：新版暂不支持查看").pic(PIC));
            vodList.add(Vod.create().id("Status_yidong").name("移动：新版暂不支持查看").pic(PIC));
            vodList.add(Vod.create().id("Status_baidu").name("百度：新版暂不支持查看").pic(PIC));
            vodList.add(Vod.create().id("Status_pan123").name("123：新版暂不支持查看").pic(PIC));
        }
        return Response.create().vods(vodList).page().string();
    }

    @Override
    public String detailContent(List<String> ids) throws Exception {
        String vodId = ids.get(0);
        Vod item = Vod.create().id(vodId)
                .name("公众号")
                .pic(PIC)
                .remarks("")
                .playFrom("公众号")
                .playUrl(TEST_STREAM)
                .director("公众号");
        // 老版点击条目会拉起扫码/登录/删缓存等宿主 UI，新版无对应功能，改为文字说明
        if (vodId.startsWith("Status_")) {
            String provider = vodId.substring("Status_".length());
            item.name("Cookie状态：" + provider);
            item.content("新版 API 暂不支持查看 Cookie 状态（老版 CookieStatus 无对应功能）。");
            item.remarks("新版暂不支持查看");
        } else if (!vodId.startsWith("http")) {
            item.content("新版 API 暂不支持在此设置/删除网盘 Cookie（老版扫码登录流程无对应功能），"
                    + "请按新版 Cloud 的 ext 配置方式填写 Cookie。");
        }
        return Response.create().vod(item).string();
    }

    @Override
    public String playerContent(String flag, String id, List<String> vipFlags) throws Exception {
        return Response.create().url(TEST_STREAM).string();
    }
}
