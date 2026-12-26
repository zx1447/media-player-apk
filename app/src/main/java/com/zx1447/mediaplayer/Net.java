package com.zx1447.mediaplayer;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

public class Net {
    public static final String UA = "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36";
    private static final Map<String, Bitmap> IMG_CACHE = new HashMap<>();

    // 代理设置（MainActivity 写入）：开启后抓取/图片走本地 SOCKS5
    public static volatile boolean proxyEnabled = false;
    public static volatile boolean proxyOnlyForeign = true;
    private static final String[] FOREIGN = {
            "iwara.tv", "fileditch", "filester", "cdn.cr", "realbooru.com", "sankaku", "konachan.com",
            "hentai-cosplay.com", "cosplayjav.pl", "danbooru", "gelbooru", "yande.re",
            "91dongman", "hanime1.me", "github.com", "githubusercontent.com"
    };

    public static boolean proxyApplies(String host) {
        if (!proxyEnabled || host == null || !ProxyCore.isRunning()) return false; // 没填订阅/核心没跑 -> 走系统网络（含系统VPN）
        if (!proxyOnlyForeign) return true;
        String h = host.toLowerCase();
        for (String f : FOREIGN) if (h.contains(f)) return true;
        return false;
    }

    public static HttpURLConnection open(String url) throws Exception { return openMode(url, -1); }

    // mode: -1=自动(按代理设置) 0=强制直连(系统网络/VPN) 1=强制内置SOCKS5
    public static HttpURLConnection openMode(String url, int mode) throws Exception {
        URL u = new URL(url);
        boolean useProxy = mode == 1 ? ProxyCore.isRunning() : mode == 0 ? false : proxyApplies(u.getHost());
        if (useProxy) {
            Proxy p = new Proxy(Proxy.Type.SOCKS, new InetSocketAddress("127.0.0.1", ProxyCore.SOCKS_PORT));
            return (HttpURLConnection) u.openConnection(p);
        }
        return (HttpURLConnection) u.openConnection();
    }

    public static class Resp {
        public int code;
        public String body = "";
        public String finalUrl = "";
    }

    public static Resp get(String url) throws Exception { return request("GET", url, null, null); }

    public static String refererFor(String host) {
        if (host == null) return "";
        String h = host.toLowerCase();
        if (h.contains("fileditch")) return "https://fileditchalbums.st/";
        if (h.contains("filester") || h.contains("cdn.cr")) return "https://filester.me/";
        if (h.contains("iwara")) return "https://www.iwara.tv/";
        if (h.contains("hanime1")) return "https://hanime1.me/";
        if (h.contains("realbooru")) return "https://realbooru.com/";
        if (h.contains("sankaku")) return "https://chan.sankakucomplex.com/";
        return "https://" + h + "/";
    }

    public static class Probe {
        public int code = -1; public long total = -1; public String range = ""; public String host = ""; public String err = ""; public String ct = ""; public String magic = "";
        public String describe() {
            return "探活HTTP " + code + (code == 206 ? "(支持Range)" : code == 200 ? "(忽略Range)" : "")
                    + (total > 0 ? " 大小" + (total / 1048576) + "MB" : "") + (host.isEmpty() ? "" : " 主机" + host)
                    + (ct.isEmpty() ? "" : " 类型" + ct) + (magic.isEmpty() ? "" : " 首字节" + magic)
                    + (err.isEmpty() ? "" : " 错误" + err);
        }
    }

    // 探活：Range 请求 2 字节，看是否真支持 Range（206）还是忽略（200，大文件 moov 在尾部会一直缓冲）
    public static Probe probeInfo(String url, String auth) {
        Probe pr = new Probe();
        try {
            HttpURLConnection c = open(url);
            c.setConnectTimeout(12000);
            c.setReadTimeout(15000);
            c.setInstanceFollowRedirects(true);
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Range", "bytes=0-1");
            c.setRequestProperty("Accept", "video/mp4,video/*,*/*;q=0.8");
            c.setRequestProperty("Accept-Encoding", "identity");
            c.setRequestProperty("Sec-Fetch-Dest", "video");
            c.setRequestProperty("Sec-Fetch-Mode", "no-cors");
            String ref = refererFor(new URL(url).getHost());
            if (!ref.isEmpty()) c.setRequestProperty("Referer", ref);
            if (auth != null && !auth.isEmpty()) c.setRequestProperty("Authorization", auth);
            pr.code = c.getResponseCode();
            pr.host = c.getURL().getHost();
            pr.range = c.getHeaderField("Content-Range") == null ? "" : c.getHeaderField("Content-Range");
            if (!pr.range.isEmpty() && pr.range.contains("/")) {
                try { pr.total = Long.parseLong(pr.range.substring(pr.range.lastIndexOf('/') + 1).trim()); } catch (Exception ignored) {}
            }
            if (pr.total <= 0) pr.total = c.getContentLengthLong();
            pr.ct = c.getContentType() == null ? "" : c.getContentType();
            try {
                InputStream in = pr.code >= 400 ? c.getErrorStream() : c.getInputStream();
                if (in != null) {
                    byte[] buf = new byte[16];
                    int n = in.read(buf);
                    if (n > 0) {
                        StringBuilder sb = new StringBuilder();
                        for (int i = 0; i < n; i++) sb.append(String.format("%02x", buf[i]));
                        pr.magic = sb.toString();
                    }
                }
            } catch (Exception ignored) {}
            c.disconnect();
            return pr;
        } catch (Exception e) { pr.err = e.getClass().getSimpleName(); return pr; }
    }

    public static int probe(String url, String auth) { return probeInfo(url, auth).code; }

    public static Resp request(String method, String url, Map<String, String> headers, String body) throws Exception {
        HttpURLConnection c = open(url);
        c.setRequestMethod(method);
        c.setConnectTimeout(15000);
        c.setReadTimeout(25000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", UA);
        c.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/json,*/*");
        c.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8");
        if (headers != null) for (Map.Entry<String, String> e : headers.entrySet()) c.setRequestProperty(e.getKey(), e.getValue());
        if (body != null) {
            c.setDoOutput(true);
            OutputStream os = c.getOutputStream();
            os.write(body.getBytes(StandardCharsets.UTF_8));
            os.close();
        }
        Resp r = new Resp();
        r.code = c.getResponseCode();
        r.finalUrl = c.getURL().toString();
        InputStream in = r.code >= 400 ? c.getErrorStream() : c.getInputStream();
        if (in != null) {
            BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            String line;
            int total = 0;
            while ((line = br.readLine()) != null) {
                sb.append(line).append('\n');
                total += line.length();
                if (total > 4_000_000) break;
            }
            br.close();
            r.body = sb.toString();
        }
        c.disconnect();
        return r;
    }

    public static Bitmap image(String url) {
        if (url == null || url.isEmpty()) return null;
        if (url.startsWith("/") || url.startsWith("file://")) {
            // 下载区本地图片
            String path = url.startsWith("file://") ? url.substring(7) : url;
            try {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(path, o);
                int sample = 1;
                while (o.outWidth / sample > 1440 || o.outHeight / sample > 1440) sample *= 2;
                BitmapFactory.Options o2 = new BitmapFactory.Options();
                o2.inSampleSize = sample;
                return BitmapFactory.decodeFile(path, o2);
            } catch (Exception e) { return null; }
        }
        synchronized (IMG_CACHE) {
            Bitmap b = IMG_CACHE.get(url);
            if (b != null) return b;
        }
        try {
            HttpURLConnection c = open(url);
            c.setConnectTimeout(12000);
            c.setReadTimeout(20000);
            c.setInstanceFollowRedirects(true);
            c.setRequestProperty("User-Agent", UA);
            if (c.getResponseCode() != 200) { c.disconnect(); return null; }
            InputStream in = c.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
                if (bos.size() > 12_000_000) break;
            }
            in.close();
            c.disconnect();
            byte[] data = bos.toByteArray();
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, o);
            int sample = 1;
            while (o.outWidth / sample > 1080 || o.outHeight / sample > 1080) sample *= 2;
            BitmapFactory.Options o2 = new BitmapFactory.Options();
            o2.inSampleSize = sample;
            Bitmap bmp = BitmapFactory.decodeByteArray(data, 0, data.length, o2);
            if (bmp != null) synchronized (IMG_CACHE) {
                if (IMG_CACHE.size() > 120) IMG_CACHE.clear();
                IMG_CACHE.put(url, bmp);
            }
            return bmp;
        } catch (Exception e) {
            return null;
        }
    }

    public static String unescape(String s) {
        if (s == null) return "";
        return s.replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'")
                .replace("&lt;", "<").replace("&gt;", ">").replace("\\/", "/").trim();
    }

    public static String stripTags(String s) {
        if (s == null) return "";
        return unescape(s.replaceAll("<[^>]+>", " ")).replaceAll("\\s+", " ").trim();
    }
}
