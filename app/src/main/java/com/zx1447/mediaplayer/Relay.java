package com.zx1447.mediaplayer;

import android.util.Base64;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

// 本地 HTTP 中转：播放器 -> 127.0.0.1:18081 -> (SOCKS5 代理) -> 目标站
// 加 UA/Referer 请求头，透传 Range，自动跟重定向、解 chunked（旧版原样转发会让播放器解析失败）
public class Relay {
    public static final int PORT = 18081;
    private static boolean started = false;
    public static volatile String lastLog = "";

    public static synchronized void ensureStarted() {
        if (started) return;
        started = true;
        new Thread(() -> {
            try {
                ServerSocket server = new ServerSocket(PORT, 50, java.net.InetAddress.getByName("127.0.0.1"));
                while (true) {
                    Socket client = server.accept();
                    new Thread(() -> handle(client)).start();
                }
            } catch (Exception ignored) {
                started = false;
            }
        }).start();
    }

    public static String wrap(String url, String auth) { return wrap(url, auth, -1); }

    // mode: -1自动 0强制直连 1强制内置代理（换路重试用）
    public static String wrap(String url, String auth, int mode) {
        ensureStarted();
        String u = Base64.encodeToString(url.getBytes(StandardCharsets.UTF_8), Base64.URL_SAFE | Base64.NO_WRAP);
        String a = auth == null ? "" : Base64.encodeToString(auth.getBytes(StandardCharsets.UTF_8), Base64.URL_SAFE | Base64.NO_WRAP);
        return "http://127.0.0.1:" + PORT + "/?u=" + u + (a.isEmpty() ? "" : "&a=" + a) + "&p=" + mode;
    }

    private static String header(String head, String name) {
        for (String line : head.split("\r\n")) {
            int i = line.indexOf(':');
            if (i > 0 && line.substring(0, i).trim().equalsIgnoreCase(name)) return line.substring(i + 1).trim();
        }
        return null;
    }

    private static void handle(Socket client) {
        HttpURLConnection conn = null;
        try {
            InputStream cin = client.getInputStream();
            StringBuilder head = new StringBuilder();
            int b;
            while ((b = cin.read()) >= 0) {
                head.append((char) b);
                if (head.toString().endsWith("\r\n\r\n")) break;
                if (head.length() > 16384) break;
            }
            String headStr = head.toString();
            String first = headStr.split("\r\n")[0];
            String path = first.split(" ")[1];
            Map<String, String> params = new HashMap<>();
            int qm = path.indexOf('?');
            if (qm >= 0) {
                for (String pair : path.substring(qm + 1).split("&")) {
                    int i = pair.indexOf('=');
                    if (i > 0) params.put(pair.substring(0, i), pair.substring(i + 1));
                }
            }
            String target = new String(Base64.decode(params.get("u"), Base64.URL_SAFE), StandardCharsets.UTF_8);
            String auth = params.containsKey("a")
                    ? new String(Base64.decode(params.get("a"), Base64.URL_SAFE), StandardCharsets.UTF_8) : null;

            int mode = -1;
            try { mode = Integer.parseInt(params.getOrDefault("p", "-1")); } catch (Exception ignored) {}
            client.setSoTimeout(30000);
            conn = Net.openMode(target, mode);
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(20000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", Net.UA);
            conn.setRequestProperty("Accept", "*/*");
            conn.setRequestProperty("Accept-Encoding", "identity");
            String ref = Net.refererFor(new URL(target).getHost());
            if (!ref.isEmpty()) conn.setRequestProperty("Referer", ref);
            String range = header(headStr, "Range");
            if (range != null) conn.setRequestProperty("Range", range);
            if (auth != null && !auth.isEmpty()) conn.setRequestProperty("Authorization", auth);

            int code = conn.getResponseCode();
            long total = conn.getContentLengthLong();
            String cr = conn.getHeaderField("Content-Range");
            if (cr != null && cr.contains("/")) {
                try { total = Long.parseLong(cr.substring(cr.lastIndexOf('/') + 1).trim()); } catch (Exception ignored) {}
            }
            // 解析播放器 Range: bytes=start-end / start- / -suffix
            long wantStart = -1, wantEnd = -1;
            if (range != null && range.startsWith("bytes=")) {
                try {
                    String[] parts = range.substring(6).split("-", -1);
                    if (parts[0].isEmpty()) { // suffix
                        long suffix = Long.parseLong(parts[1]);
                        if (total > 0) { wantStart = Math.max(0, total - suffix); wantEnd = total - 1; }
                    } else {
                        wantStart = Long.parseLong(parts[0]);
                        wantEnd = parts.length > 1 && !parts[1].isEmpty() ? Long.parseLong(parts[1]) : -1;
                    }
                } catch (Exception ignored) { wantStart = -1; wantEnd = -1; }
            }
            InputStream sin = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            boolean synth = code == 200 && wantStart > 0 && total > wantStart && sin != null;
            long segLen;
            int outCode = code;
            String outRange = cr;
            if (synth) {
                // 上游忽略 Range 回了整文件：本地跳过前缀，只回请求段并合成 206，
                // 否则播放器找尾部 moov 时要把几 GB 从头缓冲、一直 00:00。
                long toSkip = wantStart;
                byte[] skipBuf = new byte[262144];
                while (toSkip > 0) {
                    int n = sin.read(skipBuf, 0, (int) Math.min(skipBuf.length, toSkip));
                    if (n < 0) break;
                    toSkip -= n;
                }
                long end = wantEnd >= wantStart ? Math.min(wantEnd, total - 1) : total - 1;
                segLen = end - wantStart + 1;
                outCode = 206;
                outRange = "bytes " + wantStart + "-" + end + "/" + total;
            } else if (code == 200 && wantStart == 0 && wantEnd >= 0 && total > 0 && sin != null) {
                segLen = Math.min(wantEnd, total - 1) + 1;
                outCode = 206;
                outRange = "bytes 0-" + (segLen - 1) + "/" + total;
            } else {
                segLen = conn.getContentLengthLong();
            }
            lastLog = "Relay上游HTTP " + code + " Range请求" + (range == null ? "无" : range)
                    + " 总大小" + (total > 0 ? (total / 1048576) + "MB" : "未知")
                    + (synth ? " 已合成206跳过" + (wantStart / 1048576) + "MB" : "")
                    + " 路由" + (mode == 0 ? "直连" : mode == 1 ? "内置代理" : "自动");
            OutputStream cout = client.getOutputStream();
            StringBuilder resp = new StringBuilder();
            resp.append("HTTP/1.1 ").append(outCode).append(outCode == 206 ? " Partial Content" : " OK").append("\r\n");
            String ct = conn.getContentType();
            resp.append("Content-Type: ").append(ct != null ? ct : "video/mp4").append("\r\n");
            if (segLen >= 0) resp.append("Content-Length: ").append(segLen).append("\r\n");
            if (outRange != null) resp.append("Content-Range: ").append(outRange).append("\r\n");
            resp.append("Accept-Ranges: bytes\r\n");
            resp.append("Connection: close\r\n\r\n");
            cout.write(resp.toString().getBytes(StandardCharsets.UTF_8));
            cout.flush();
            if (sin != null) {
                byte[] buf = new byte[65536];
                long remain = segLen >= 0 ? segLen : Long.MAX_VALUE;
                int n;
                while (remain > 0 && (n = sin.read(buf, 0, (int) Math.min(buf.length, remain))) > 0) {
                    cout.write(buf, 0, n);
                    cout.flush();
                    remain -= n;
                }
                sin.close();
            }
            cout.flush();
            client.close();
        } catch (Exception e) {
            lastLog = "Relay错误 " + e.getClass().getSimpleName() + ": " + e.getMessage();
            try { client.close(); } catch (Exception ignored) {}
        } finally {
            if (conn != null) conn.disconnect();
        }
    }
}
