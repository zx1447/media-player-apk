package com.zx1447.mediaplayer;

import org.json.JSONObject;

public class Item {
    public String title = "";
    public String url = "";        // 直链或页面链接
    public String thumb = "";
    public String source = "";     // 来源标注
    public String author = "";
    public String authorUrl = "";
    public String type = "video";  // video / image / folder / drive / server / page
    public String category = "";
    public String extra = "";      // WebDAV Authorization 头等
    public long ts = 0;            // 时间戳（排序用）
    public long progress = 0;      // 播放进度 ms

    public Item() {}

    public Item(String title, String url, String thumb, String source, String type, String category, long ts) {
        this.title = title == null ? "" : title;
        this.url = url == null ? "" : url;
        this.thumb = thumb == null ? "" : thumb;
        this.source = source == null ? "" : source;
        this.type = type;
        this.category = category;
        this.ts = ts;
    }

    public String id() { return category + "|" + url; }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("title", title); o.put("url", url); o.put("thumb", thumb);
            o.put("source", source); o.put("author", author); o.put("authorUrl", authorUrl);
            o.put("type", type); o.put("category", category); o.put("extra", extra);
            o.put("ts", ts); o.put("progress", progress);
        } catch (Exception ignored) {}
        return o;
    }

    public static Item fromJson(JSONObject o) {
        Item it = new Item();
        it.title = o.optString("title"); it.url = o.optString("url");
        it.thumb = o.optString("thumb"); it.source = o.optString("source");
        it.author = o.optString("author"); it.authorUrl = o.optString("authorUrl");
        it.type = o.optString("type", "video"); it.category = o.optString("category");
        it.extra = o.optString("extra"); it.ts = o.optLong("ts");
        it.progress = o.optLong("progress");
        return it;
    }

    public Item copy() { return fromJson(toJson()); }
}
