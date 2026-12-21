package com.github.catvod.spider;

import android.content.Context;
import android.util.Base64;

import com.github.catvod.bean.Class;
import com.github.catvod.bean.Sub;
import com.github.catvod.bean.Vod;
import com.github.catvod.crawler.Spider;
import com.github.catvod.utils.Image;
import com.github.catvod.utils.Response;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Local（原 lushunming/AndroidCatVodSpider 老版 API），移植到 FongMi 新版 API：
 * Result->Response、Util.isMedia/isSub/getExt/removeExt 类内复刻（老实现）、
 * 封面图走实例 proxy()+proxyUrl()（老版静态 Proxy 分发 do=local 已不存在）、
 * utils.Image 的 FOLDER/VIDEO 常量新仓库有，直接用；
 * Environment/ThumbnailUtils 等 Android 类用反射调用（真机行为不变，本地编译桩无此类）。
 */
public class Local extends Spider {

    private SimpleDateFormat format;

    @Override
    public void init(Context context, String extend) {
        format = new SimpleDateFormat("yyyy/MM/dd HH:mm:ss", Locale.getDefault());
    }

    @Override
    public String homeContent(boolean filter) throws Exception {
        List<Class> classes = new ArrayList<>();
        classes.add(Class.create().id(externalStoragePath()).name("本地文件").flag("1"));
        File[] files = new File("/storage").listFiles();
        if (files == null) return Response.create().classes(classes).vods(new ArrayList<>()).string();
        List<String> exclude = Arrays.asList("emulated", "sdcard", "self");
        for (File file : files) {
            if (exclude.contains(file.getName())) continue;
            classes.add(Class.create().id(file.getAbsolutePath()).name(file.getName()).flag("1"));
        }
        return Response.create().classes(classes).vods(new ArrayList<>()).string();
    }

    @Override
    public String categoryContent(String tid, String pg, boolean filter, HashMap<String, String> extend) throws Exception {
        List<Vod> items = new ArrayList<>();
        List<Vod> media = new ArrayList<>();
        List<Vod> folders = new ArrayList<>();
        File[] files = new File(tid).listFiles();
        if (files == null) return Response.create().vods(items).string();
        Arrays.sort(files, (a, b) -> a.getName().compareTo(b.getName()));
        for (File file : files) {
            if (file.getName().startsWith(".")) continue;
            if (file.isDirectory()) folders.add(create(file));
            else if (isMedia(file.getName())) media.add(create(file));
        }
        items.addAll(folders);
        items.addAll(media);
        return Response.create().vods(items).page().string();
    }

    @Override
    public String detailContent(List<String> ids) {
        String url = ids.get(0);
        if (url.startsWith("http")) {
            String name = url.substring(url.lastIndexOf('/') + 1);
            return Response.create().vod(create(name, url)).string();
        } else {
            File file = new File(ids.get(0));
            return Response.create().vod(create(file.getName(), file.getAbsolutePath())).string();
        }
    }

    @Override
    public String playerContent(String flag, String id, List<String> vipFlags) throws Exception {
        if (id.startsWith("http")) {
            return Response.create().url(id).string();
        } else {
            return Response.create().url("file://" + id).subs(getSubs(id)).string();
        }
    }

    private Vod create(String name, String url) {
        return Vod.create().typeName("FongMi").id(url).name(name).pic(Image.VIDEO)
                .playFrom("播放").playUrl(name + "$" + url);
    }

    private Vod create(File file) {
        return Vod.create().id(file.getAbsolutePath()).name(file.getName())
                .pic(file.isFile() ? proxyUrl(java.util.Map.of("path",
                        Base64.encodeToString(file.getAbsolutePath().getBytes(), Base64.DEFAULT | Base64.URL_SAFE))) : Image.FOLDER)
                .remarks(format.format(file.lastModified()))
                .tag(file.isDirectory() ? "folder" : "file");
    }

    private static byte[] getBase64(String path) {
        // 反射调用 ThumbnailUtils.createVideoThumbnail(path, MINI_KIND) + Bitmap.compress(JPEG)
        try {
            java.lang.Class<?> thumbnails = java.lang.Class.forName("android.provider.MediaStore$Images$Thumbnails");
            int miniKind = thumbnails.getField("MINI_KIND").getInt(null);
            Object bitmap = java.lang.Class.forName("android.media.ThumbnailUtils")
                    .getMethod("createVideoThumbnail", String.class, int.class)
                    .invoke(null, path, miniKind);
            if (bitmap == null) return Base64.decode(Image.VIDEO.split("base64,")[1], Base64.DEFAULT);
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            java.lang.Class<?> compressFormat = java.lang.Class.forName("android.graphics.Bitmap$CompressFormat");
            @SuppressWarnings({"unchecked", "rawtypes"})
            Object jpeg = Enum.valueOf((java.lang.Class<Enum>) compressFormat, "JPEG");
            bitmap.getClass().getMethod("compress", compressFormat, int.class, java.io.OutputStream.class)
                    .invoke(bitmap, jpeg, 100, baos);
            return baos.toByteArray();
        } catch (Exception e) {
            return Base64.decode(Image.VIDEO.split("base64,")[1], Base64.DEFAULT);
        }
    }

    private static String externalStoragePath() {
        // 反射调用 Environment.getExternalStorageDirectory().getAbsolutePath()
        try {
            Object dir = java.lang.Class.forName("android.os.Environment")
                    .getMethod("getExternalStorageDirectory").invoke(null);
            return ((File) dir).getAbsolutePath();
        } catch (Exception e) {
            return "/storage/emulated/0";
        }
    }

    private List<Sub> getSubs(String path) {
        File file = new File(path);
        File[] files = file.getParentFile() == null ? null : file.getParentFile().listFiles();
        if (files == null || files.length == 0) return Collections.emptyList();
        List<Sub> subs = new ArrayList<>();
        for (File f : files) {
            String ext = getExt(f.getName());
            if (isSub(ext)) subs.add(Sub.create().name(removeExt(f.getName())).format(ext).url("file://" + f.getAbsolutePath()));
        }
        return subs;
    }

    @Override
    public Object[] proxy(Map<String, String> params) {
        String path = new String(Base64.decode(params.get("path"), Base64.DEFAULT | Base64.URL_SAFE));
        Object[] result = new Object[3];
        result[0] = 200;
        result[1] = "application/octet-stream";
        result[2] = new ByteArrayInputStream(getBase64(path));
        return result;
    }

    // 老版 Util.isMedia/isSub/getExt/removeExt
    private static final List<String> MEDIA = Arrays.asList("mp4", "mkv", "wmv", "flv", "avi", "iso", "mpg", "ts", "mp3", "aac", "flac", "m4a", "ape", "ogg");
    private static final List<String> SUB = Arrays.asList("srt", "ass", "ssa", "vtt");

    private static boolean isMedia(String text) {
        return MEDIA.contains(getExt(text).toLowerCase());
    }

    private static boolean isSub(String ext) {
        return SUB.contains(ext);
    }

    private static String getExt(String name) {
        return name.contains(".") ? name.substring(name.lastIndexOf(".") + 1) : name;
    }

    private static String removeExt(String text) {
        return text.contains(".") ? text.substring(0, text.lastIndexOf(".")) : text;
    }
}
