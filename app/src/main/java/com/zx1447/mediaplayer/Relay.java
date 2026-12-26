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

    public static String wrap(String url, String auth) {
        ensureStarted();
        String u = Base64.encodeToString(url.getBytes(StandardCharsets.UTF_8), Base64.URL_SAFE | Base64.NO_WRAP);
        String a = auth == null ? "" : Base64.encodeToString(auth.getBytes(StandardCharsets.UTF_8), Base64.URL_SAFE | Base64.NO_WRAP);
        return "http://127.0.0.1:" + PORT + "/?u=" + u + (a.isEmpty() ? "" : "&a=" + a);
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

            conn = Net.open(target); // 内置代理适用于该站时走 SOCKS5，否则系统网络
            conn.setConnectTimeout(20000);
            conn.setReadTimeout(60000);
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
            OutputStream cout = client.getOutputStream();
            StringBuilder resp = new StringBuilder();
            resp.append("HTTP/1.1 ").append(code).append(code == 206 ? " Partial Content" : " OK").append("\r\n");
            String ct = conn.getContentType();
            resp.append("Content-Type: ").append(ct != null ? ct : "video/mp4").append("\r\n");
            long len = conn.getContentLengthLong();
            if (len >= 0) resp.append("Content-Length: ").append(len).append("\r\n");
            String cr = conn.getHeaderField("Content-Range");
            if (cr != null) resp.append("Content-Range: ").append(cr).append("\r\n");
            resp.append("Accept-Ranges: bytes\r\n");
            resp.append("Connection: close\r\n\r\n");
            cout.write(resp.toString().getBytes(StandardCharsets.UTF_8));

            InputStream sin = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            if (sin != null) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = sin.read(buf)) > 0) {
                    cout.write(buf, 0, n);
                    cout.flush();
                }
                sin.close();
            }
            cout.flush();
            client.close();
        } catch (Exception e) {
            try { client.close(); } catch (Exception ignored) {}
        } finally {
            if (conn != null) conn.disconnect();
        }
    }
}
