package com.zx1447.mediaplayer;

import android.util.Base64;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

// 本地 HTTP 中转：播放器 -> 127.0.0.1:18081 -> (SOCKS5 代理) -> 目标站，支持 Range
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
        try {
            InputStream cin = client.getInputStream();
            StringBuilder head = new StringBuilder();
            int b, matched = 0;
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
            URL url = new URL(target);
            boolean https = url.getProtocol().equals("https");
            int port = url.getPort() > 0 ? url.getPort() : (https ? 443 : 80);

            Socket sock;
            if (Net.proxyApplies(url.getHost())) {
                Proxy proxy = new Proxy(Proxy.Type.SOCKS, new InetSocketAddress("127.0.0.1", ProxyCore.SOCKS_PORT));
                sock = new Socket(proxy);
            } else {
                sock = new Socket();
            }
            sock.connect(new InetSocketAddress(url.getHost(), port), 20000);
            sock.setSoTimeout(60000);
            if (https) {
                SSLSocketFactory f = (SSLSocketFactory) SSLSocketFactory.getDefault();
                SSLSocket ssl = (SSLSocket) f.createSocket(sock, url.getHost(), port, true);
                ssl.startHandshake();
                sock = ssl;
            }
            String reqPath = url.getPath().isEmpty() ? "/" : url.getPath();
            if (url.getQuery() != null) reqPath += "?" + url.getQuery();
            StringBuilder req = new StringBuilder();
            req.append("GET ").append(reqPath).append(" HTTP/1.1\r\n");
            req.append("Host: ").append(url.getHost()).append("\r\n");
            req.append("User-Agent: ").append(Net.UA).append("\r\n");
            req.append("Accept: */*\r\n");
            String ref = Net.refererFor(url.getHost());
            if (!ref.isEmpty()) req.append("Referer: ").append(ref).append("\r\n");
            String range = header(headStr, "Range");
            if (range != null) req.append("Range: ").append(range).append("\r\n");
            if (auth != null && !auth.isEmpty()) req.append("Authorization: ").append(auth).append("\r\n");
            req.append("Connection: close\r\n\r\n");
            OutputStream sout = sock.getOutputStream();
            sout.write(req.toString().getBytes(StandardCharsets.UTF_8));
            sout.flush();

            InputStream sin = sock.getInputStream();
            OutputStream cout = client.getOutputStream();
            byte[] buf = new byte[32768];
            int n;
            while ((n = sin.read(buf)) > 0) {
                cout.write(buf, 0, n);
                cout.flush();
            }
            sock.close();
            client.close();
        } catch (Exception e) {
            try { client.close(); } catch (Exception ignored) {}
        }
    }
}
