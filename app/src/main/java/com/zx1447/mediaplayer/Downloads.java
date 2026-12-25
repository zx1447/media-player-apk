package com.zx1447.mediaplayer;

import android.content.Context;
import android.os.Environment;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

// 链接下载：粘贴直链自动下载到手机本地「下载区」，走代理设置（Net.proxyApplies）
public class Downloads {
    public static class Task {
        public String url = "";
        public String name = "";
        public String path = "";
        public String type = "video"; // video / image
        public long total = -1;
        public long done = 0;
        public String state = "等待中"; // 下载中 / 完成 / 失败：… / 已取消
        public volatile boolean cancelled = false;

        public int percent() {
            if (total <= 0) return -1;
            return (int) Math.min(100, done * 100 / total);
        }

        public String progressText() {
            if (state.equals("完成")) return "已下载 " + fmt(done);
            if (state.startsWith("失败") || state.equals("已取消")) return state;
            int p = percent();
            return "下载中 " + (p >= 0 ? p + "% " : "") + fmt(done) + (total > 0 ? " / " + fmt(total) : "");
        }
    }

    public static final List<Task> TASKS = new CopyOnWriteArrayList<>();
    public static volatile Runnable onUpdate = null;

    public static String fmt(long bytes) {
        if (bytes < 1024) return bytes + "B";
        if (bytes < 1024 * 1024) return String.format(java.util.Locale.CHINA, "%.1fKB", bytes / 1024.0);
        if (bytes < 1024L * 1024 * 1024) return String.format(java.util.Locale.CHINA, "%.1fMB", bytes / 1048576.0);
        return String.format(java.util.Locale.CHINA, "%.2fGB", bytes / 1073741824.0);
    }

    public static File dir(Context ctx) {
        File base = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        if (base == null) base = new File(ctx.getFilesDir(), "downloads");
        File d = new File(base, "媒体播放器下载");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    public static boolean isImageUrl(String url) {
        String low = url.toLowerCase().split("\\?")[0];
        return low.endsWith(".jpg") || low.endsWith(".jpeg") || low.endsWith(".png")
                || low.endsWith(".webp") || low.endsWith(".gif") || low.endsWith(".bmp");
    }

    private static String fileNameOf(String url, String disposition, String contentType) {
        String name = "";
        if (disposition != null) {
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("filename\\*?=(?:UTF-8'')?\"?([^\";]+)\"?", java.util.regex.Pattern.CASE_INSENSITIVE)
                    .matcher(disposition);
            if (m.find()) name = m.group(1).trim();
        }
        if (name.isEmpty()) {
            String path = url.split("\\?")[0].split("#")[0];
            name = path.substring(path.lastIndexOf('/') + 1);
        }
        try { name = URLDecoder.decode(name, "UTF-8"); } catch (Exception ignored) {}
        name = name.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
        if (name.isEmpty() || name.equals(".") || name.equals("..")) {
            String ext = ".mp4";
            if (contentType != null) {
                if (contentType.contains("image/jpeg")) ext = ".jpg";
                else if (contentType.contains("image/png")) ext = ".png";
                else if (contentType.contains("image/webp")) ext = ".webp";
                else if (contentType.contains("image/gif")) ext = ".gif";
                else if (contentType.contains("video/webm")) ext = ".webm";
                else if (contentType.contains("video/x-matroska")) ext = ".mkv";
            }
            name = "下载_" + System.currentTimeMillis() + ext;
        }
        if (!name.contains(".")) name += isImageUrl(url) ? ".jpg" : ".mp4";
        return name;
    }

    private static File uniqueFile(File dir, String name) {
        File f = new File(dir, name);
        if (!f.exists()) return f;
        int dot = name.lastIndexOf('.');
        String stem = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        for (int i = 1; i < 1000; i++) {
            f = new File(dir, stem + "(" + i + ")" + ext);
            if (!f.exists()) return f;
        }
        return new File(dir, stem + "_" + System.currentTimeMillis() + ext);
    }

    private static void notifyUpdate() {
        Runnable r = onUpdate;
        if (r != null) r.run();
    }

    // 开始下载（后台线程）。auth 可为 WebDAV Authorization 头，空串表示不用。
    public static Task start(Context ctx, String url, String title, String auth) {
        Task t = new Task();
        t.url = url;
        t.name = title == null || title.isEmpty() ? url.substring(url.lastIndexOf('/') + 1) : title;
        t.type = isImageUrl(url) ? "image" : "video";
        TASKS.add(0, t);
        notifyUpdate();
        Context app = ctx.getApplicationContext();
        new Thread(() -> run(app, t, auth == null ? "" : auth)).start();
        return t;
    }

    private static void run(Context ctx, Task t, String auth) {
        File out = null;
        File part = null;
        try {
            t.state = "下载中";
            notifyUpdate();
            HttpURLConnection c = Net.open(t.url); // 走代理设置：外站走代理开关
            c.setConnectTimeout(20000);
            c.setReadTimeout(60000);
            c.setInstanceFollowRedirects(true);
            c.setRequestProperty("User-Agent", Net.UA);
            c.setRequestProperty("Accept", "*/*");
            if (!auth.isEmpty()) c.setRequestProperty("Authorization", auth);
            int code = c.getResponseCode();
            if (code < 200 || code >= 300) {
                t.state = "失败：HTTP " + code + "（直链可能过期/被挡，开代理再试）";
                c.disconnect();
                notifyUpdate();
                return;
            }
            String contentType = c.getContentType();
            if (contentType != null && contentType.startsWith("image/")) t.type = "image";
            if (contentType != null && contentType.startsWith("video/")) t.type = "video";
            t.total = c.getContentLengthLong();
            String name = fileNameOf(c.getURL().toString(), c.getHeaderField("Content-Disposition"), contentType);
            t.name = name;
            out = uniqueFile(dir(ctx), name);
            part = new File(out.getParentFile(), out.getName() + ".part");
            t.path = out.getAbsolutePath();
            InputStream in = c.getInputStream();
            FileOutputStream fos = new FileOutputStream(part);
            byte[] buf = new byte[65536];
            int n;
            long lastNotify = 0;
            while ((n = in.read(buf)) > 0) {
                if (t.cancelled) {
                    fos.close(); in.close(); c.disconnect();
                    part.delete();
                    t.state = "已取消";
                    notifyUpdate();
                    return;
                }
                fos.write(buf, 0, n);
                t.done += n;
                long now = System.currentTimeMillis();
                if (now - lastNotify > 500) { lastNotify = now; notifyUpdate(); }
            }
            fos.flush();
            fos.close();
            in.close();
            c.disconnect();
            if (t.total > 0 && t.done < t.total) {
                part.delete();
                t.state = "失败：下载不完整 " + fmt(t.done) + "/" + fmt(t.total);
                notifyUpdate();
                return;
            }
            if (!part.renameTo(out)) {
                t.state = "失败：保存文件出错";
                notifyUpdate();
                return;
            }
            t.state = "完成";
            // 入库到下载区（本地文件，离线可播）
            Store store = new Store(ctx);
            Item it = new Item(out.getName(), out.getAbsolutePath(),
                    t.type.equals("image") ? out.getAbsolutePath() : "",
                    "下载区·" + fmt(t.done), t.type, "下载", System.currentTimeMillis());
            it.extra = t.url; // 原链接
            store.addDownload(it);
            notifyUpdate();
        } catch (Exception e) {
            if (part != null) part.delete();
            t.state = "失败：" + (e.getMessage() == null ? e.toString() : e.getMessage());
            notifyUpdate();
        }
    }

    public static List<Task> active() {
        List<Task> out = new ArrayList<>();
        for (Task t : TASKS) if (!t.state.equals("完成")) out.add(t);
        return out;
    }
}
