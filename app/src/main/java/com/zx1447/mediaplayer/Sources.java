package com.zx1447.mediaplayer;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class Sources {

    public static class Result {
        public List<Item> items = new ArrayList<>();
        public String status = "";
    }

    public static String decodeName(String s) {
        if (s == null) return "";
        try { return java.net.URLDecoder.decode(s.replace("+", "%2B"), "UTF-8"); }
        catch (Exception e) { return s; }
    }

    // 在链接附近找真实封面图（poster/src/data-src/srcset），选离链接最近的
    private static String findThumb(String html, int center) {
        int from = Math.max(0, center - 3000);
        int to = Math.min(html.length(), center + 3000);
        String chunk = html.substring(from, to);
        String best = ""; int bestDist = Integer.MAX_VALUE;
        Matcher m = Pattern.compile("(?:poster|src|data-src|data-original|data-lazy-src)=\"([^\"]+\\.(?:jpg|jpeg|png|webp)(?:\\?[^\"]*)?)\"", Pattern.CASE_INSENSITIVE).matcher(chunk);
        while (m.find()) {
            String u = Net.unescape(m.group(1));
            String low = u.toLowerCase();
            if (low.contains("logo") || low.contains("icon") || low.contains("avatar")
                    || low.contains("sprite") || low.contains("placeholder") || low.contains("favicon")) continue;
            if (u.startsWith("//")) u = "https:" + u;
            else if (u.startsWith("/")) continue;
            int dist = Math.abs((from + m.start()) - center);
            if (low.contains("thumb") || low.contains("preview") || low.contains("cover") || low.contains("poster")) dist -= 800;
            if (dist < bestDist) { bestDist = dist; best = u; }
        }
        if (best.isEmpty()) {
            Matcher sm = Pattern.compile("srcset=\"([^\"]+)\"").matcher(chunk);
            while (sm.find()) {
                String first = sm.group(1).trim().split("[ ,]+")[0];
                if (first.startsWith("//")) first = "https:" + first;
                if (first.startsWith("http") && first.matches(".*\\.(jpg|jpeg|png|webp).*")) { best = Net.unescape(first); break; }
            }
        }
        return best;
    }

    private static String enc(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (Exception e) { return s; }
    }

    private static void dedupe(List<Item> items) {
        Set<String> seen = new HashSet<>();
        items.removeIf(it -> it.url.isEmpty() || !seen.add(it.url));
    }

    // 私房写真过滤：排除漫展/展会/现场/舞台/路人合影
    private static final String[] CONVENTION_WORDS = {
        "漫展", "展会", "现场", "舞台", "路人", "合影", "街拍", "展台", "会展",
        "convention", "comiket", "comic-con", "comic con", "expo", "festival",
        "parade", "cosplay_event", "anime_expo", "otakon", "katsucon", "dragon_con",
        "made in asia", "brussels comic", "taipei expo", "event_photo"
    };
    public static boolean isConventionText(String t) {
        if (t == null) return false;
        String low = t.toLowerCase();
        for (String w : CONVENTION_WORDS) if (low.contains(w)) return true;
        return false;
    }
    public static boolean isConventionItem(Item it) {
        return isConventionText(it.title) || isConventionText(it.source) || isConventionText(it.url);
    }
    public static boolean isImageCat(String cat) {
        return cat.equals("写真") || cat.equals("Cosplay") || cat.equals("真人");
    }

    public static Result fetch(String cat, String keyword) {
        Result r = new Result();
        StringBuilder st = new StringBuilder();
        long now = System.currentTimeMillis();
        try {
            switch (cat) {
                case "视频": {
                    Result a = fileditch("https://fileditchalbums.st/sexha6jma8", cat);
                    r.items.addAll(a.items); st.append(a.status).append("  ");
                    Result b = hanime(keyword, cat);
                    r.items.addAll(b.items); st.append(b.status);
                    break;
                }
                case "filester": {
                    Result a = filester("https://filester.me/f/8dbd539a6b8c49b9", cat);
                    r.items.addAll(a.items); st.append(a.status);
                    break;
                }
                case "iwara全部": {
                    Result a = iwaraVideos(keyword, cat, "iwara全部视频");
                    r.items.addAll(a.items); st.append(a.status);
                    break;
                }
                case "MMD": {
                    Result a = iwaraVideos(keyword.isEmpty() ? "MMD" : keyword, cat, "iwara·MMD筛选");
                    r.items.addAll(a.items); st.append(a.status);
                    break;
                }
                case "HMV": {
                    Result a = iwaraVideos(keyword.isEmpty() ? "HMV" : "HMV " + keyword, cat, "iwara·HMV");
                    r.items.addAll(a.items); st.append(a.status).append("  ");
                    Result b = chineseHmv(cat, keyword);
                    r.items.addAll(b.items); st.append(b.status);
                    break;
                }
                case "里番": {
                    Result a = iwaraVideos(keyword.isEmpty() ? "里番" : keyword, cat, "iwara·里番");
                    r.items.addAll(a.items); st.append(a.status).append("  ");
                    Result b = chineseHmv(cat, keyword);
                    r.items.addAll(b.items); st.append(b.status).append("  ");
                    Result c = hanime(keyword, cat);
                    r.items.addAll(c.items); st.append(c.status);
                    break;
                }
                case "Cosplay": {
                    Result p1 = htmlImages("https://ciyuandao.com/photo", cat, "次元岛·私影");
                    r.items.addAll(p1.items); st.append(p1.status).append("  ");
                    Result p2 = htmlImages("https://cosplay8.com/photo", cat, "Cosplay8·私房写真");
                    r.items.addAll(p2.items); st.append(p2.status).append("  ");
                    // 大尺度真人 cosplay 多渠道
                    Result a = realbooru(keyword.isEmpty() ? "cosplay photoshoot -convention" : "cosplay photoshoot " + keyword, cat, "Realbooru·私房");
                    r.items.addAll(a.items); st.append(a.status).append("  ");
                    Result b = sankaku("https://sankakuapi.com/posts", keyword.isEmpty() ? "cosplay gravure -convention" : "cosplay " + keyword, cat, "Sankaku·私房");
                    r.items.addAll(b.items); st.append(b.status).append("  ");
                    Result c = sankaku("https://idol.sankakuapi.com/posts", keyword.isEmpty() ? "cosplay gravure -convention" : "cosplay " + keyword, cat, "IdolComplex·私房");
                    r.items.addAll(c.items); st.append(c.status).append("  ");
                    Result d = htmlImages("https://hentai-cosplay.com/", cat, "HentaiCosplay图集");
                    r.items.addAll(d.items); st.append(d.status).append("  ");
                    Result e = htmlImages("https://www.meitulu.com/", cat, "中文私房写真站·每日上新");
                    r.items.addAll(e.items); st.append(e.status).append("  ");
                    Result f = htmlImages("https://www.e3sag.com/", cat, "LoLo星写真屋·私房");
                    r.items.addAll(f.items); st.append(f.status).append("  ");
                    Result g = htmlImages("https://www.ricovill.com/", cat, "绘铃乐园·私房");
                    r.items.addAll(g.items); st.append(g.status);
                    break;
                }
                case "写真": {
                    Result p1 = htmlImages("https://ciyuandao.com/photo", cat, "次元岛·私影");
                    r.items.addAll(p1.items); st.append(p1.status).append("  ");
                    Result p2 = htmlImages("https://cosplay8.com/photo", cat, "Cosplay8·私房写真");
                    r.items.addAll(p2.items); st.append(p2.status).append("  ");
                    Result a = sankaku("https://idol.sankakuapi.com/posts", keyword.isEmpty() ? "gravure photoshoot -convention" : keyword, cat, "IdolComplex·私房写真");
                    r.items.addAll(a.items); st.append(a.status).append("  ");
                    Result b = realbooru(keyword.isEmpty() ? "photoshoot indoors -convention" : keyword, cat, "Realbooru·私房");
                    r.items.addAll(b.items); st.append(b.status).append("  ");
                    Result c = htmlImages("https://www.meitulu.com/", cat, "中文私房写真站·每日上新");
                    r.items.addAll(c.items); st.append(c.status).append("  ");
                    Result d = htmlImages("https://cosplayjav.pl/", cat, "CosplayJav图集");
                    r.items.addAll(d.items); st.append(d.status).append("  ");
                    Result e2 = htmlImages("https://www.e3sag.com/", cat, "LoLo星写真屋·私房");
                    r.items.addAll(e2.items); st.append(e2.status).append("  ");
                    Result f2 = htmlImages("https://www.ricovill.com/", cat, "绘铃乐园·私房");
                    r.items.addAll(f2.items); st.append(f2.status);
                    break;
                }
                case "真人": {
                    Result p1 = htmlImages("https://ciyuandao.com/photo", cat, "次元岛·私影");
                    r.items.addAll(p1.items); st.append(p1.status).append("  ");
                    Result p2 = htmlImages("https://cosplay8.com/photo", cat, "Cosplay8·私房写真");
                    r.items.addAll(p2.items); st.append(p2.status).append("  ");
                    Result a = realbooru(keyword.isEmpty() ? "photoshoot indoors -convention" : keyword, cat, "Realbooru·私房");
                    r.items.addAll(a.items); st.append(a.status).append("  ");
                    Result b = sankaku("https://idol.sankakuapi.com/posts", keyword.isEmpty() ? "gravure -convention" : keyword, cat, "IdolComplex·私房");
                    r.items.addAll(b.items); st.append(b.status).append("  ");
                    Result c2 = htmlImages("https://www.ricovill.com/", cat, "绘铃乐园·私房");
                    r.items.addAll(c2.items); st.append(c2.status).append("  ");
                    Result d2 = htmlImages("https://www.e3sag.com/", cat, "LoLo星写真屋·私房");
                    r.items.addAll(d2.items); st.append(d2.status);
                    break;
                }
                default:
                    st.append("本区无自动来源，可粘贴直链添加");
            }
        } catch (Exception e) {
            st.append("抓取异常:").append(e.getMessage());
        }
        if (isImageCat(cat)) {
            int before = r.items.size();
            r.items.removeIf(Sources::isConventionItem);
            if (before > r.items.size()) st.append("  私房过滤:去掉漫展/现场").append(before - r.items.size()).append("条");
        }
        dedupe(r.items);
        // 无时间戳的按抓取顺序排（越靠前越新）
        for (int i = 0; i < r.items.size(); i++) {
            if (r.items.get(i).ts <= 0) r.items.get(i).ts = now - i * 1000L;
        }
        r.status = st.toString();
        return r;
    }

    // ---------- fileditch 相册 ----------
    public static Result fileditch(String albumUrl, String cat) {
        Result r = new Result();
        int okPages = 0, lastCode = 0;
        for (int p = 1; p <= 5; p++) {
            try {
                String url = albumUrl + (albumUrl.contains("?") ? "&" : "?") + "p=" + p;
                Net.Resp resp = Net.get(url);
                lastCode = resp.code;
                if (resp.code != 200) break;
                okPages++;
                Matcher m = Pattern.compile("href=\"(https?://[^\"]+\\.mp4[^\"]*)\"").matcher(resp.body);
                int before = r.items.size();
                while (m.find()) {
                    String link = Net.unescape(m.group(1));
                    String name = decodeName(link.substring(link.lastIndexOf('/') + 1));
                    String thumb = findThumb(resp.body, m.start());
                    r.items.add(new Item(name, link, thumb, "fileditch相册", "video", cat, 0));
                }
                if (r.items.size() == before) break;
            } catch (Exception e) {
                lastCode = -1;
                break;
            }
        }
        dedupe(r.items);
        r.status = "fileditch:" + (r.items.isEmpty() ? "✗" + lastCode + "(挡抓取就粘贴直链)" : "✓" + r.items.size() + "个/" + okPages + "页");
        return r;
    }

    // ---------- filester 相册（手机本地抓列表/封面，播放时本地换直链） ----------
    public static Result filester(String albumUrl, String cat) {
        Result r = new Result();
        int okPages = 0, lastCode = 0;
        String base = albumUrl.replaceAll("\\?.*$", "");
        for (int p = 1; p <= 12; p++) {
            try {
                Net.Resp resp = Net.get(base + "?page=" + p);
                lastCode = resp.code;
                if (resp.code != 200) break;
                okPages++;
                int before = r.items.size();
                Matcher m = Pattern.compile(
                        "data-name=\"([^\"]+)\"\\s+data-size=\"(\\d+)\"\\s+data-date=\"([^\"]*)\"\\s+onclick=\"window\\.location\\.href='/d/([A-Za-z0-9_-]+)'\"[\\s\\S]*?<img src=\"(/t/[^\"]+)\"",
                        Pattern.CASE_INSENSITIVE).matcher(resp.body);
                while (m.find()) {
                    String name = Net.unescape(m.group(1));
                    String low = name.toLowerCase();
                    if (!(low.endsWith(".mp4") || low.endsWith(".mkv") || low.endsWith(".webm") || low.endsWith(".mov"))) continue;
                    long ts = 0;
                    try {
                        ts = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US)
                                .parse(m.group(3)).getTime();
                    } catch (Exception ignored) {}
                    Item it = new Item(name, "https://filester.me/d/" + m.group(4),
                            "https://filester.me" + m.group(5), "filester·bunbun", "page", cat, ts);
                    long size = 0;
                    try { size = Long.parseLong(m.group(2)); } catch (Exception ignored) {}
                    if (size > 0) it.author = size >= 1073741824L
                            ? String.format(java.util.Locale.US, "%.2f GB", size / 1073741824.0)
                            : String.format(java.util.Locale.US, "%.0f MB", size / 1048576.0);
                    r.items.add(it);
                }
                if (r.items.size() == before) break;
                if (!resp.body.contains("href=\"?page=" + (p + 1) + "\"")) break;
            } catch (Exception e) {
                lastCode = -1;
                break;
            }
        }
        dedupe(r.items);
        r.status = "filester:" + (r.items.isEmpty() ? "✗" + lastCode + "(挡抓取就开代理试试)" : "✓" + r.items.size() + "个/" + okPages + "页");
        return r;
    }

    // filester 详情页解析直链（播放前调用；token 绑请求 IP 且 30 分钟过期，必须本机现换）
    public static String filesterResolve(String pageUrl) {
        try {
            String slug = pageUrl.replaceAll("\\?.*$", "");
            slug = slug.substring(slug.lastIndexOf('/') + 1);
            java.util.Map<String, String> h = new java.util.HashMap<>();
            h.put("Content-Type", "application/json");
            h.put("Referer", pageUrl);
            Net.Resp resp = Net.request("POST", "https://filester.me/v2/api/public/view", h,
                    "{\"file_slug\":\"" + slug + "\"}");
            if (resp.code != 200) return null;
            JSONObject o = new JSONObject(resp.body);
            String server = o.optString("server"), file = o.optString("file"), token = o.optString("token");
            if (server.isEmpty() || file.isEmpty() || token.isEmpty()) return null;
            return server + "/v2/" + file + "?token=" + token;
        } catch (Exception ignored) {}
        return null;
    }

    // ---------- iwara 视频 ----------
    public static Result iwaraVideos(String query, String cat, String label) {
        Result r = new Result();
        int okPages = 0, lastCode = 0;
        Set<String> seen = new HashSet<>();
        for (int page = 0; page < 5; page++) {
        try {
            String url = "https://www.iwara.tv/videos?sort=date&page=" + page + (query.isEmpty() ? "" : "&query=" + enc(query));
            Net.Resp resp = Net.get(url);
            lastCode = resp.code;
            if (resp.code != 200) break;
            okPages++;
            String html = resp.body;
            Matcher m = Pattern.compile("href=\"((?:https://www\\.iwara\\.tv)?/video/[A-Za-z0-9_-]+[^\"]*)\"[^>]*>(.*?)</a>", Pattern.DOTALL).matcher(html);
            while (m.find() && r.items.size() < 300) {
                String link = Net.unescape(m.group(1));
                if (!link.startsWith("http")) link = "https://www.iwara.tv" + link;
                if (!seen.add(link)) continue;
                String title = Net.stripTags(m.group(2));
                if (title.isEmpty() || title.length() < 2) continue;
                Item it = new Item(title, link, "", label, "page", cat, 0);
                int from = Math.max(0, m.start() - 1500);
                int to = Math.min(html.length(), m.end() + 2500);
                String chunk = html.substring(from, to);
                Matcher am = Pattern.compile("href=\"((?:https://www\\.iwara\\.tv)?/profile/[^\"]+)\"[^>]*>(.*?)</a>", Pattern.DOTALL).matcher(chunk);
                if (am.find()) {
                    String au = Net.unescape(am.group(1));
                    it.authorUrl = au.startsWith("http") ? au : "https://www.iwara.tv" + au;
                    it.author = Net.stripTags(am.group(2));
                }
                it.thumb = findThumb(html, m.start());
                r.items.add(it);
            }
        } catch (Exception e) {
            lastCode = -1;
            break;
        }
        }
        r.status = label + ":" + (r.items.isEmpty()
                ? "✗" + lastCode + "没解析到(可能需登录/挡抓取，开代理试试)"
                : "✓" + r.items.size() + "个/" + okPages + "页");
        return r;
    }

    // iwara 详情页解析直链（播放前调用）
    public static String iwaraResolve(String pageUrl) {
        try {
            Net.Resp resp = Net.get(pageUrl);
            if (resp.code != 200) return null;
            Matcher m = Pattern.compile("(https?://[^\"'\\\\ ]+\\.(?:mp4|m3u8)[^\"'\\\\ ]*)").matcher(resp.body);
            while (m.find()) {
                String u = Net.unescape(m.group(1));
                if (!u.contains("thumbnail") && !u.contains("preview")) return u;
            }
        } catch (Exception ignored) {}
        return null;
    }

    public static Result iwaraImages(String query, String cat) {
        Result r = new Result();
        try {
            String url = "https://www.iwara.tv/images?sort=date" + (query.isEmpty() ? "" : "&query=" + enc(query));
            Net.Resp resp = Net.get(url);
            if (resp.code != 200) { r.status = "iwara图片:✗" + resp.code; return r; }
            Matcher m = Pattern.compile("(?:src|data-src)=\"(https?://[^\"]+\\.(?:jpg|png|webp)[^\"]*)\"").matcher(resp.body);
            Set<String> seen = new HashSet<>();
            while (m.find() && r.items.size() < 60) {
                String u = Net.unescape(m.group(1));
                if (u.contains("avatar") || u.contains("logo") || !seen.add(u)) continue;
                r.items.add(new Item("iwara图片", u, u, "iwara图片区", "image", cat, 0));
            }
            r.status = "iwara图片:" + (r.items.isEmpty() ? "✗没解析到" : "✓" + r.items.size());
        } catch (Exception e) {
            r.status = "iwara图片:✗" + e.getMessage();
        }
        return r;
    }

    // ---------- hanime1 里番（本地走代理抓取，标签=关键词筛选） ----------
    public static Result hanime(String keyword, String cat) {
        Result r = new Result();
        try {
            String url = keyword.isEmpty()
                    ? "https://hanime1.me/"
                    : "https://hanime1.me/search?query=" + enc(keyword);
            Net.Resp resp = Net.get(url);
            if (resp.code != 200) { r.status = "hanime1:✗" + resp.code + "(开代理试试)"; return r; }
            String html = resp.body;
            Matcher m = Pattern.compile("href=\"((?:https://hanime1\\.me)?/watch\\?v=[^\"]+)\"[^>]*>(.*?)</a>", Pattern.DOTALL).matcher(html);
            Set<String> seen = new HashSet<>();
            while (m.find() && r.items.size() < 80) {
                String link = Net.unescape(m.group(1));
                if (!link.startsWith("http")) link = "https://hanime1.me" + link;
                if (!seen.add(link)) continue;
                String inner = m.group(2);
                String title = Net.stripTags(inner);
                Matcher tm = Pattern.compile("title=\"([^\"]+)\"").matcher(inner);
                if (tm.find()) title = Net.unescape(tm.group(1));
                if (title.isEmpty() || title.length() < 2) continue;
                Item it = new Item(title, link, "", "hanime1·里番", "page", cat, 0);
                it.thumb = findThumb(html, m.start());
                r.items.add(it);
            }
            r.status = "hanime1:" + (r.items.isEmpty() ? "✗没解析到(可能需代理/登录)" : "✓" + r.items.size());
        } catch (Exception e) {
            r.status = "hanime1:✗" + e.getMessage();
        }
        return r;
    }

    // ---------- 中文里番/HMV 站（地址常换，抓不到标状态） ----------
    public static Result chineseHmv(String cat, String keyword) {
        Result r = new Result();
        String[] sites = {"https://91dongman88.pages.dev/"};
        for (String site : sites) {
            try {
                Net.Resp resp = Net.get(site);
                if (resp.code != 200) { r.status = "中文里番站:✗" + resp.code + "(地址常换，可粘贴直链)"; continue; }
                Matcher m = Pattern.compile("(https?://[^\"'\\\\ ]+\\.(?:mp4|m3u8)[^\"'\\\\ ]*)").matcher(resp.body);
                while (m.find() && r.items.size() < 30) {
                    String u = Net.unescape(m.group(1));
                    r.items.add(new Item(decodeName(u.substring(u.lastIndexOf('/') + 1)), u, "", "中文里番站", "video", cat, 0));
                }
                r.status = "中文里番站:" + (r.items.isEmpty() ? "✗首页无直链(需进站复制直链粘贴)" : "✓" + r.items.size());
            } catch (Exception e) {
                r.status = "中文里番站:✗" + e.getMessage();
            }
        }
        return r;
    }

    // ---------- Realbooru 真人（API 已关，网页抓取） ----------
    public static Result realbooru(String tags, String cat, String label) {
        Result r = new Result();
        try {
            String url = "https://realbooru.com/index.php?page=post&s=list&tags=" + enc(tags.replace(' ', '+'));
            Net.Resp resp = Net.get(url);
            if (resp.code != 200) { r.status = label + ":✗" + resp.code; return r; }
            Matcher m = Pattern.compile("thumbnails/([0-9a-f]{2})/([0-9a-f]{2})/thumbnail_([0-9a-f]{32})\\.(jpg|png|webp)").matcher(resp.body);
            Set<String> seen = new HashSet<>();
            while (m.find() && r.items.size() < 60) {
                String md5 = m.group(3);
                if (!seen.add(md5)) continue;
                String thumb = "https://realbooru.com/thumbnails/" + m.group(1) + "/" + m.group(2) + "/thumbnail_" + md5 + "." + m.group(4);
                String full = "https://realbooru.com/images/" + m.group(1) + "/" + m.group(2) + "/" + md5 + "." + m.group(4);
                Item it = new Item("真人 " + md5.substring(0, 8), full, thumb, label, "image", cat, 0);
                r.items.add(it);
            }
            r.status = label + ":" + (r.items.isEmpty() ? "✗没解析到" : "✓" + r.items.size());
        } catch (Exception e) {
            r.status = label + ":✗" + e.getMessage();
        }
        return r;
    }

    // ---------- Sankaku / IdolComplex API ----------
    public static Result sankaku(String apiBase, String tags, String cat, String label) {
        Result r = new Result();
        try {
            String url = apiBase + "?limit=40" + (tags.isEmpty() ? "" : "&tags=" + enc(tags));
            Net.Resp resp = Net.get(url);
            if (resp.code != 200) { r.status = label + ":✗" + resp.code; return r; }
            JSONArray a = new JSONArray(resp.body);
            int noUrl = 0;
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                String file = o.optString("file_url");
                if (file.isEmpty() || file.equals("null")) file = o.optString("sample_url");
                if (file.isEmpty() || file.equals("null")) file = o.optString("preview_url");
                if (file.isEmpty() || file.equals("null")) { noUrl++; continue; }
                String thumb = o.optString("preview_url");
                if (thumb.isEmpty() || thumb.equals("null")) thumb = file;
                Item it = new Item(label + " " + o.optString("id"), file, thumb, label, "image", cat, 0);
                JSONObject author = o.optJSONObject("author");
                if (author != null) it.author = author.optString("display_name", author.optString("name"));
                JSONObject created = o.optJSONObject("created_at");
                if (created != null) it.ts = created.optLong("s") * 1000L;
                JSONArray tg = o.optJSONArray("tags");
                if (tg != null && tg.length() > 0) {
                    StringBuilder sb = new StringBuilder();
                    for (int j = 0; j < tg.length(); j++) {
                        JSONObject t = tg.optJSONObject(j);
                        if (t != null) sb.append(t.optString("name_en")).append(' ');
                    }
                    if (sb.length() > 0) { String all = sb.toString().trim(); it.title = all.length() > 90 ? all.substring(0, 90) : all; }
                }
                if (isConventionText(it.title) || isConventionText(file)) { noUrl++; continue; }
                r.items.add(it);
            }
            r.status = label + ":" + (r.items.isEmpty()
                    ? "✗" + (noUrl > 0 ? "直链需登录/已过滤(" + noUrl + "条)" : "无结果")
                    : "✓" + r.items.size() + (noUrl > 0 ? "(另" + noUrl + "条需登录)" : ""));
        } catch (Exception e) {
            r.status = label + ":✗" + e.getMessage();
        }
        return r;
    }

    // ---------- Konachan API ----------
    public static Result konachan(String tags, String cat, String label) {
        Result r = new Result();
        try {
            String url = "https://konachan.com/post.json?limit=40&tags=" + enc(tags);
            Net.Resp resp = Net.get(url);
            if (resp.code != 200) { r.status = label + ":✗" + resp.code; return r; }
            JSONArray a = new JSONArray(resp.body);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                String file = o.optString("file_url");
                if (file.isEmpty()) continue;
                Item it = new Item(o.optString("tags"), file, o.optString("preview_url", file), label, "image", cat, o.optLong("created_at") * 1000L);
                it.author = o.optString("author");
                r.items.add(it);
            }
            r.status = label + ":" + (r.items.isEmpty() ? "✗无结果" : "✓" + r.items.size());
        } catch (Exception e) {
            r.status = label + ":✗" + e.getMessage();
        }
        return r;
    }

    // ---------- 图集站通用图片扫描 ----------
    public static Result htmlImages(String siteUrl, String cat, String label) {
        Result r = new Result();
        try {
            Net.Resp resp = Net.get(siteUrl);
            if (resp.code != 200) { r.status = label + ":✗" + resp.code; return r; }
            Matcher m = Pattern.compile("(?:src|data-src|data-original|data-lazy-src)=\"([^\"]+\\.(?:jpg|jpeg|png|webp)[^\"]*)\"", Pattern.CASE_INSENSITIVE).matcher(resp.body);
            Set<String> seen = new HashSet<>();
            String origin = siteUrl.replaceAll("(https?://[^/]+).*", "$1");
            while (m.find() && r.items.size() < 60) {
                String u = Net.unescape(m.group(1));
                if (u.startsWith("//")) u = "https:" + u;
                else if (u.startsWith("/")) u = origin + u;
                else if (!u.startsWith("http")) continue;
                String low = u.toLowerCase();
                if (low.contains("logo") || low.contains("avatar") || low.contains("icon") || low.contains("banner")) continue;
                if (isConventionText(u)) continue;
                String ctx = resp.body.substring(Math.max(0, m.start() - 400), Math.min(resp.body.length(), m.end() + 400));
                Matcher tm = Pattern.compile("(?:alt|title)=\"([^\"]{2,80})\"").matcher(ctx);
                String title = label;
                if (tm.find()) title = Net.unescape(tm.group(1)).trim();
                if (isConventionText(title)) continue;
                if (!seen.add(u)) continue;
                r.items.add(new Item(title.isEmpty() ? label : title, u, u, label, "image", cat, 0));
            }
            r.status = label + ":" + (r.items.isEmpty() ? "✗没解析到" : "✓" + r.items.size());
        } catch (Exception e) {
            r.status = label + ":✗" + e.getMessage();
        }
        return r;
    }
}
