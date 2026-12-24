package com.zx1447.mediaplayer;

import android.content.Context;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileWriter;
import java.io.InputStreamReader;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

// 内嵌 sing-box 核心：用户自己的节点 -> 本地 SOCKS5 127.0.0.1:2080
// 支持解析：vless / trojan / ss / vmess / hysteria2 / tuic / socks / http
// 不内置任何节点。
public class ProxyCore {
    public static final int SOCKS_PORT = 2080;
    private static Process process = null;
    private static String lastLog = "";

    public static class Node {
        public String raw = "";
        public String protocol = "";
        public String remark = "";
        public String server = "";
        public int port = 0;
        public boolean supported = false;
        public String note = "";
        public JSONObject outbound = null;

        public String label() {
            String name = remark.isEmpty() ? server + ":" + port : remark;
            return "[" + protocol + "] " + name + (supported ? "" : "（不支持：" + note + "）");
        }
    }

    // ---------- 订阅 / 节点解析 ----------
    public static List<Node> parseSubscription(String text) {
        List<Node> out = new ArrayList<>();
        String body = text.trim();
        // 订阅常为 base64 整包
        if (!body.contains("://")) {
            try {
                String decoded = new String(Base64.decode(body.replaceAll("\\s", ""), Base64.DEFAULT), StandardCharsets.UTF_8);
                if (decoded.contains("://")) body = decoded;
            } catch (Exception ignored) {}
        }
        for (String line : body.split("\\r?\\n")) {
            line = line.trim();
            if (line.contains("://")) {
                Node n = parseNode(line);
                if (n != null) out.add(n);
            }
        }
        return out;
    }

    private static Map<String, String> query(String q) {
        Map<String, String> m = new HashMap<>();
        if (q == null) return m;
        for (String pair : q.split("&")) {
            int i = pair.indexOf('=');
            if (i > 0) {
                try { m.put(pair.substring(0, i), URLDecoder.decode(pair.substring(i + 1), "UTF-8")); }
                catch (Exception e) { m.put(pair.substring(0, i), pair.substring(i + 1)); }
            }
        }
        return m;
    }

    private static String dec(String s) {
        try { return URLDecoder.decode(s, "UTF-8"); } catch (Exception e) { return s; }
    }

    private static String b64(String s) {
        try {
            String t = s.replace('-', '+').replace('_', '/');
            while (t.length() % 4 != 0) t += "=";
            return new String(Base64.decode(t, Base64.DEFAULT), StandardCharsets.UTF_8);
        } catch (Exception e) { return ""; }
    }

    public static Node parseNode(String raw) {
        Node n = new Node();
        n.raw = raw.trim();
        try {
            String s = n.raw;
            int hash = s.indexOf('#');
            if (hash >= 0) { n.remark = dec(s.substring(hash + 1)); s = s.substring(0, hash); }
            int schemeEnd = s.indexOf("://");
            if (schemeEnd < 0) return null;
            n.protocol = s.substring(0, schemeEnd).toLowerCase();
            String rest = s.substring(schemeEnd + 3);

            if (n.protocol.equals("vmess")) {
                JSONObject v = new JSONObject(b64(rest));
                n.server = v.optString("add");
                n.port = v.optInt("port");
                if (n.remark.isEmpty()) n.remark = v.optString("ps");
                JSONObject o = baseOutbound("vmess", n);
                o.put("uuid", v.optString("id"));
                o.put("security", v.optString("scy", "auto"));
                o.put("alter_id", v.optInt("aid"));
                applyTransportTls(o, v.optString("net"), v.optString("path"), v.optString("host"),
                        v.optString("tls").equals("tls"), v.optString("sni", v.optString("host")), null, null);
                n.outbound = o; n.supported = true;
                return n;
            }

            String queryStr = null;
            int qm = rest.indexOf('?');
            if (qm >= 0) { queryStr = rest.substring(qm + 1); rest = rest.substring(0, qm); }
            Map<String, String> q = query(queryStr);

            String userinfo = "";
            int at = rest.lastIndexOf('@');
            String hostPort = rest;
            if (at >= 0) { userinfo = rest.substring(0, at); hostPort = rest.substring(at + 1); }
            // host:port（支持 [ipv6]:port）
            if (hostPort.startsWith("[")) {
                int close = hostPort.indexOf(']');
                n.server = hostPort.substring(1, close);
                n.port = Integer.parseInt(hostPort.substring(close + 2).replaceAll("[^0-9]", ""));
            } else {
                int colon = hostPort.lastIndexOf(':');
                n.server = hostPort.substring(0, colon);
                n.port = Integer.parseInt(hostPort.substring(colon + 1).replaceAll("[^0-9].*", ""));
            }

            switch (n.protocol) {
                case "vless": {
                    JSONObject o = baseOutbound("vless", n);
                    o.put("uuid", dec(userinfo));
                    if (q.containsKey("flow")) o.put("flow", q.get("flow"));
                    applyTransportTls(o, q.getOrDefault("type", "tcp"), q.get("path"), q.get("host"),
                            "tls".equals(q.get("security")) || "reality".equals(q.get("security")),
                            q.getOrDefault("sni", q.get("host")), q, q.get("security"));
                    n.outbound = o; n.supported = true;
                    break;
                }
                case "trojan": {
                    JSONObject o = baseOutbound("trojan", n);
                    o.put("password", dec(userinfo));
                    applyTransportTls(o, q.getOrDefault("type", "tcp"), q.get("path"), q.get("host"),
                            true, q.getOrDefault("sni", q.get("host")), q, "tls");
                    n.outbound = o; n.supported = true;
                    break;
                }
                case "ss": {
                    String methodPass = userinfo.contains(":") ? dec(userinfo) : b64(userinfo);
                    int c = methodPass.indexOf(':');
                    if (c < 0) { n.note = "ss 格式不对"; break; }
                    JSONObject o = baseOutbound("shadowsocks", n);
                    o.put("method", methodPass.substring(0, c));
                    o.put("password", methodPass.substring(c + 1));
                    n.outbound = o; n.supported = true;
                    if (q.containsKey("plugin")) n.note = "带 plugin，可能不通";
                    break;
                }
                case "hysteria2":
                case "hy2": {
                    JSONObject o = baseOutbound("hysteria2", n);
                    o.put("password", dec(userinfo));
                    JSONObject tls = new JSONObject();
                    tls.put("enabled", true);
                    tls.put("server_name", q.getOrDefault("sni", n.server));
                    if ("1".equals(q.get("insecure"))) tls.put("insecure", true);
                    o.put("tls", tls);
                    if (q.containsKey("obfs-password")) {
                        JSONObject obfs = new JSONObject();
                        obfs.put("type", q.getOrDefault("obfs", "salamander"));
                        obfs.put("password", q.get("obfs-password"));
                        o.put("obfs", obfs);
                    }
                    n.outbound = o; n.supported = true;
                    break;
                }
                case "tuic": {
                    String up = dec(userinfo);
                    int c = up.indexOf(':');
                    JSONObject o = baseOutbound("tuic", n);
                    o.put("uuid", c >= 0 ? up.substring(0, c) : up);
                    o.put("password", c >= 0 ? up.substring(c + 1) : "");
                    o.put("congestion_control", q.getOrDefault("congestion_control", "bbr"));
                    JSONObject tls = new JSONObject();
                    tls.put("enabled", true);
                    tls.put("server_name", q.getOrDefault("sni", n.server));
                    if ("1".equals(q.get("allow_insecure"))) tls.put("insecure", true);
                    o.put("tls", tls);
                    n.outbound = o; n.supported = true;
                    break;
                }
                case "socks":
                case "socks5": {
                    JSONObject o = baseOutbound("socks", n);
                    o.put("version", "5");
                    String up = userinfo.contains(":") ? dec(userinfo) : b64(userinfo);
                    int c = up.indexOf(':');
                    if (c >= 0) { o.put("username", up.substring(0, c)); o.put("password", up.substring(c + 1)); }
                    n.outbound = o; n.supported = true;
                    break;
                }
                case "http":
                case "https": {
                    JSONObject o = baseOutbound("http", n);
                    String up = dec(userinfo);
                    int c = up.indexOf(':');
                    if (c >= 0) { o.put("username", up.substring(0, c)); o.put("password", up.substring(c + 1)); }
                    if (n.protocol.equals("https")) {
                        JSONObject tls = new JSONObject();
                        tls.put("enabled", true);
                        tls.put("server_name", n.server);
                        o.put("tls", tls);
                    }
                    n.outbound = o; n.supported = true;
                    break;
                }
                default:
                    n.note = "协议未支持";
            }
        } catch (Exception e) {
            n.supported = false;
            n.note = "解析失败:" + e.getMessage();
        }
        return n;
    }

    private static JSONObject baseOutbound(String type, Node n) throws Exception {
        JSONObject o = new JSONObject();
        o.put("type", type);
        o.put("tag", "proxy");
        o.put("server", n.server);
        o.put("server_port", n.port);
        return o;
    }

    private static void applyTransportTls(JSONObject o, String net, String path, String host,
                                          boolean tlsOn, String sni, Map<String, String> q, String security) throws Exception {
        if (tlsOn) {
            JSONObject tls = new JSONObject();
            tls.put("enabled", true);
            if (sni != null && !sni.isEmpty()) tls.put("server_name", sni);
            JSONObject utls = new JSONObject();
            utls.put("enabled", true);
            utls.put("fingerprint", q != null ? q.getOrDefault("fp", "chrome") : "chrome");
            tls.put("utls", utls);
            if ("reality".equals(security) && q != null) {
                JSONObject reality = new JSONObject();
                reality.put("enabled", true);
                reality.put("public_key", q.getOrDefault("pbk", ""));
                reality.put("short_id", q.getOrDefault("sid", ""));
                tls.put("reality", reality);
            }
            if (q != null && "1".equals(q.get("allowInsecure"))) tls.put("insecure", true);
            o.put("tls", tls);
        }
        if (net != null && (net.equals("ws") || net.equals("grpc") || net.equals("httpupgrade"))) {
            JSONObject tr = new JSONObject();
            tr.put("type", net);
            if (net.equals("grpc")) {
                tr.put("service_name", q != null ? q.getOrDefault("serviceName", path == null ? "" : path) : (path == null ? "" : path));
            } else {
                tr.put("path", path == null || path.isEmpty() ? "/" : path);
                if (host != null && !host.isEmpty()) {
                    JSONObject headers = new JSONObject();
                    headers.put("Host", host);
                    tr.put("headers", headers);
                }
            }
            o.put("transport", tr);
        }
    }

    // ---------- 核心启停 ----------
    public static synchronized boolean isRunning() {
        if (process == null) return false;
        try { process.exitValue(); return false; } catch (IllegalThreadStateException e) { return true; }
    }

    public static synchronized String start(Context ctx, Node node) {
        stop();
        try {
            if (node == null || !node.supported || node.outbound == null) return "节点不支持：" + (node == null ? "未选" : node.note);
            JSONObject config = new JSONObject();
            JSONObject log = new JSONObject();
            log.put("level", "warn");
            config.put("log", log);
            JSONArray inbounds = new JSONArray();
            JSONObject socks = new JSONObject();
            socks.put("type", "socks");
            socks.put("tag", "socks-in");
            socks.put("listen", "127.0.0.1");
            socks.put("listen_port", SOCKS_PORT);
            inbounds.put(socks);
            config.put("inbounds", inbounds);
            JSONArray outbounds = new JSONArray();
            outbounds.put(node.outbound);
            JSONObject direct = new JSONObject();
            direct.put("type", "direct");
            direct.put("tag", "direct");
            outbounds.put(direct);
            config.put("outbounds", outbounds);
            JSONObject route = new JSONObject();
            route.put("final", "proxy");
            config.put("route", route);

            File cfg = new File(ctx.getFilesDir(), "singbox.json");
            FileWriter fw = new FileWriter(cfg);
            fw.write(config.toString());
            fw.close();

            String bin = ctx.getApplicationInfo().nativeLibraryDir + "/libsingbox.so";
            if (!new File(bin).exists()) return "核心文件不存在（此 CPU 架构未打包 sing-box）";
            ProcessBuilder pb = new ProcessBuilder(bin, "run", "-c", cfg.getAbsolutePath());
            pb.directory(ctx.getFilesDir());
            pb.redirectErrorStream(true);
            process = pb.start();
            final Process p = process;
            new Thread(() -> {
                try {
                    BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
                    String line;
                    StringBuilder sb = new StringBuilder();
                    while ((line = br.readLine()) != null) {
                        sb.append(line).append('\n');
                        if (sb.length() > 4000) sb.delete(0, sb.length() - 4000);
                        lastLog = sb.toString();
                    }
                } catch (Exception ignored) {}
            }).start();
            Thread.sleep(1200);
            if (!isRunning()) return "核心启动失败：" + lastLog;
            return "已启动：" + node.label() + "（本地 SOCKS5 127.0.0.1:" + SOCKS_PORT + "）";
        } catch (Exception e) {
            return "启动异常：" + e.getMessage();
        }
    }

    public static synchronized void stop() {
        if (process != null) {
            try { process.destroy(); } catch (Exception ignored) {}
            process = null;
        }
    }

    public static String lastLog() { return lastLog; }
}
