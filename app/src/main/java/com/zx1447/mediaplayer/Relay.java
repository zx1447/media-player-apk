package com.zx1447.mediaplayer;

import android.util.Base64;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.SequenceInputStream;
import java.net.HttpURLConnection;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.GZIPInputStream;

// 本地 HTTP 中转：播放器 -> 127.0.0.1:18081 -> (SOCKS5 代理) -> 目标站
// 手动跟跨协议重定向；先嗅探首字节再回响应头：上游回 HTML(拦截页)/gzip 时不把垃圾喂给播放器
// （否则 ExoPlayer 报 ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED）；强制 video/mp4 容器类型；
// 上游忽略 Range 时合成 206 跳过前缀，总大小未知时先探一次总大小并缓存。
public class Relay {
    public static final int PORT = 18081;
    private static boolean started = false;
    public static volatile String lastLog = "";
    private static final Map<String, Long> TOTAL_CACHE = new ConcurrentHashMap<>();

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

    private static String forcedType(String target, String upstreamCt) {
        String t = target.toLowerCase();
        int q = t.indexOf('?');
        if (q > 0) t = t.substring(0, q);
        if (t.endsWith(".mp4") || t.endsWith(".m4v")) return "video/mp4";
        if (t.endsWith(".mkv")) return "video/x-matroska";
        if (t.endsWith(".webm")) return "video/webm";
        if (t.endsWith(".m3u8")) return "application/x-mpegURL";
        if (t.endsWith(".ts")) return "video/mp2t";
        if (upstreamCt != null && upstreamCt.toLowerCase().startsWith("video/")) return upstreamCt;
        return "video/mp4";
    }

    private static String hex(byte[] b, int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(n, b.length); i++) sb.append(String.format("%02x", b[i]));
        return sb.toString();
    }

    private static boolean looksHtml(byte[] b, int n) {
        int i = 0;
        // 跳过 BOM/空白
        while (i < n && (b[i] == (byte) 0xEF || b[i] == (byte) 0xBB || b[i] == (byte) 0xBF
                || b[i] == ' ' || b[i] == '\r' || b[i] == '\n' || b[i] == '\t')) i++;
        return i < n && b[i] == '<';
    }

    private static class Up {
        HttpURLConnection conn;
        int code;
        String finalUrl = "";
        int hops = 0;
    }

    // 手动跟重定向（含 http<->https 跨协议，HttpURLConnection 自动跟不了跨协议）
    private static Up openUpstream(String target, int mode, String range, String auth, boolean altHeaders) throws Exception {
        String cur = target;
        Up up = new Up();
        for (int hop = 0; hop <= 6; hop++) {
            HttpURLConnection conn = Net.openMode(cur, mode);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(60000);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestProperty("User-Agent", Net.UA);
            conn.setRequestProperty("Accept", altHeaders ? "*/*" : "video/mp4,video/*,*/*;q=0.8");
            conn.setRequestProperty("Accept-Encoding", "identity");
            conn.setRequestProperty("Sec-Fetch-Dest", "video");
            conn.setRequestProperty("Sec-Fetch-Mode", "no-cors");
            conn.setRequestProperty("Sec-Fetch-Site", "cross-site");
            String ref = altHeaders ? "https://" + new URL(cur).getHost() + "/"
                    : Net.refererFor(new URL(cur).getHost());
            if (!ref.isEmpty()) conn.setRequestProperty("Referer", ref);
            if (range != null) conn.setRequestProperty("Range", range);
            if (auth != null && !auth.isEmpty()) conn.setRequestProperty("Authorization", auth);
            int code = conn.getResponseCode();
            up.conn = conn;
            up.code = code;
            up.finalUrl = cur;
            up.hops = hop;
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = conn.getHeaderField("Location");
                if (loc == null || loc.isEmpty()) return up;
                String next = new URL(new URL(cur), loc).toString();
                conn.disconnect();
                cur = next;
                continue;
            }
            return up;
        }
        return up;
    }

    // 总大小未知且需要跳前缀时，Range bytes=0-0 探一次（206 带 Content-Range 总数，或 200 带 Content-Length）
    private static long probeTotal(String target, int mode, String auth) {
        Long cached = TOTAL_CACHE.get(target);
        if (cached != null && cached > 0) return cached;
        try {
            Up up = openUpstream(target, mode, "bytes=0-0", auth, false);
            long total = -1;
            String cr = up.conn.getHeaderField("Content-Range");
            if (cr != null && cr.contains("/")) {
                try { total = Long.parseLong(cr.substring(cr.lastIndexOf('/') + 1).trim()); } catch (Exception ignored) {}
            }
            if (total <= 0 && up.code == 200) total = up.conn.getContentLengthLong();
            up.conn.disconnect();
            if (total > 0) TOTAL_CACHE.put(target, total);
            return total;
        } catch (Exception e) {
            return -1;
        }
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
            client.setSoTimeout(90000);
            String range = header(headStr, "Range");

            // 解析播放器 Range: bytes=start-end / start- / -suffix
            long wantStart = -1, wantEnd = -1;
            boolean suffix = false;
            long suffixLen = 0;
            if (range != null && range.startsWith("bytes=")) {
                try {
                    String[] parts = range.substring(6).split("-", -1);
                    if (parts[0].isEmpty()) {
                        suffix = true;
                        suffixLen = Long.parseLong(parts[1]);
                    } else {
                        wantStart = Long.parseLong(parts[0]);
                        wantEnd = parts.length > 1 && !parts[1].isEmpty() ? Long.parseLong(parts[1]) : -1;
                    }
                } catch (Exception ignored) { wantStart = -1; wantEnd = -1; suffix = false; }
            }

            Up up = openUpstream(target, mode, range, auth, false);
            conn = up.conn;
            int code = up.code;
            InputStream raw = code >= 400 ? conn.getErrorStream() : conn.getInputStream();

            // 先嗅探首字节再回响应头：等到真数据（或超时/HTML）才让播放器开始解析
            byte[] peek = new byte[8192];
            int peekLen = 0;
            if (raw != null) {
                while (peekLen < peek.length) {
                    int n = raw.read(peek, peekLen, peek.length - peekLen);
                    if (n < 0) break;
                    peekLen += n;
                    if (peekLen >= 64) break; // 够嗅探就先回头，别等满
                }
            }
            boolean html = wantStart <= 0 && peekLen > 0 && looksHtml(peek, peekLen);
            if ((html || code >= 400) && code != 206) {
                // 拦截页/错误页：换一组请求头重试一次，还不行就回 502，不把 HTML 喂给播放器
                try { if (raw != null) raw.close(); } catch (Exception ignored) {}
                conn.disconnect();
                up = openUpstream(target, mode, range, auth, true);
                conn = up.conn;
                code = up.code;
                raw = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
                peekLen = 0;
                if (raw != null) {
                    while (peekLen < peek.length) {
                        int n = raw.read(peek, peekLen, peek.length - peekLen);
                        if (n < 0) break;
                        peekLen += n;
                        if (peekLen >= 64) break;
                    }
                }
                html = wantStart <= 0 && peekLen > 0 && looksHtml(peek, peekLen);
            }

            String upstreamCt = conn.getContentType();
            String finalHost = "";
            try { finalHost = new URL(up.finalUrl).getHost(); } catch (Exception ignored) {}
            String magic = peekLen > 0 ? hex(peek, Math.min(16, peekLen)) : "空";
            String route = mode == 0 ? "直连" : mode == 1 ? "内置代理" : "自动";

            OutputStream cout = client.getOutputStream();
            if (html || code >= 400 || peekLen == 0) {
                lastLog = "Relay上游HTTP " + code + (html ? " 回的是HTML拦截页不是视频" : peekLen == 0 ? " 上游无数据" : "")
                        + " 主机" + finalHost + " 类型" + upstreamCt + " 首字节" + magic
                        + " Range请求" + (range == null ? "无" : range) + " 路由" + route;
                byte[] msg = ("upstream not video: HTTP " + code).getBytes(StandardCharsets.UTF_8);
                cout.write(("HTTP/1.1 502 Bad Gateway\r\nContent-Type: text/plain\r\nContent-Length: "
                        + msg.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                cout.write(msg);
                cout.flush();
                client.close();
                return;
            }

            InputStream sin = new SequenceInputStream(new ByteArrayInputStream(peek, 0, peekLen), raw);
            boolean gz = peekLen >= 2 && peek[0] == (byte) 0x1f && peek[1] == (byte) 0x8b;
            if (gz) sin = new GZIPInputStream(sin);

            long total = conn.getContentLengthLong();
            String cr = conn.getHeaderField("Content-Range");
            if (cr != null && cr.contains("/")) {
                try { total = Long.parseLong(cr.substring(cr.lastIndexOf('/') + 1).trim()); } catch (Exception ignored) {}
            }
            if (code == 200 && total > 0) TOTAL_CACHE.put(target, total);
            if (total <= 0) {
                Long cached = TOTAL_CACHE.get(target);
                if (cached != null) total = cached;
            }
            if (suffix && total > 0) {
                wantStart = Math.max(0, total - suffixLen);
                wantEnd = total - 1;
            }
            // 需要跳前缀但总大小未知：探一次总大小，探到才能合成 206
            if (!gz && code == 200 && wantStart > 0 && total <= 0) {
                long probed = probeTotal(target, mode, auth);
                if (probed > 0) total = probed;
            }

            boolean synth = !gz && code == 200 && wantStart > 0 && total > wantStart;
            long segLen;
            int outCode = code;
            String outRange = cr;
            if (synth) {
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
            } else if (!gz && code == 200 && wantStart == 0 && wantEnd >= 0 && total > 0) {
                segLen = Math.min(wantEnd, total - 1) + 1;
                outCode = 206;
                outRange = "bytes 0-" + (segLen - 1) + "/" + total;
            } else if (gz) {
                segLen = -1;
                outCode = 200;
                outRange = null;
            } else {
                segLen = conn.getContentLengthLong();
                if (outCode == 206 && segLen < 0 && total > 0 && wantStart >= 0) {
                    long end = wantEnd >= wantStart ? Math.min(wantEnd, total - 1) : total - 1;
                    segLen = end - wantStart + 1;
                }
            }
            String outType = forcedType(target, upstreamCt);
            lastLog = "Relay上游HTTP " + code + " 主机" + finalHost + " 重定向" + up.hops + "次"
                    + " 类型" + upstreamCt + "->" + outType + " 首字节" + magic
                    + " Range请求" + (range == null ? "无" : range)
                    + " 总大小" + (total > 0 ? (total / 1048576) + "MB" : "未知")
                    + (synth ? " 已合成206跳过" + (wantStart / 1048576) + "MB" : "")
                    + (gz ? " gzip已解压" : "") + " 路由" + route;
            StringBuilder resp = new StringBuilder();
            resp.append("HTTP/1.1 ").append(outCode).append(outCode == 206 ? " Partial Content" : " OK").append("\r\n");
            resp.append("Content-Type: ").append(outType).append("\r\n");
            resp.append("Content-Disposition: inline\r\n");
            if (segLen >= 0) resp.append("Content-Length: ").append(segLen).append("\r\n");
            if (outRange != null) resp.append("Content-Range: ").append(outRange).append("\r\n");
            resp.append("Accept-Ranges: bytes\r\n");
            resp.append("Connection: close\r\n\r\n");
            cout.write(resp.toString().getBytes(StandardCharsets.UTF_8));
            cout.flush();
            byte[] buf = new byte[65536];
            long remain = segLen >= 0 ? segLen : Long.MAX_VALUE;
            int n;
            while (remain > 0 && (n = sin.read(buf, 0, (int) Math.min(buf.length, remain))) > 0) {
                cout.write(buf, 0, n);
                cout.flush();
                remain -= n;
            }
            sin.close();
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
