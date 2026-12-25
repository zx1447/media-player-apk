package com.zx1447.mediaplayer;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

public class Store {
    private final SharedPreferences sp;

    public Store(Context ctx) { sp = ctx.getSharedPreferences("media_player", Context.MODE_PRIVATE); }

    public boolean getBool(String k, boolean def) { return sp.getBoolean(k, def); }
    public void putBool(String k, boolean v) { sp.edit().putBoolean(k, v).apply(); }
    public long getLong(String k, long def) { return sp.getLong(k, def); }
    public void putLong(String k, long v) { sp.edit().putLong(k, v).apply(); }
    public String getStr(String k, String def) { return sp.getString(k, def); }
    public void putStr(String k, String v) { sp.edit().putString(k, v).apply(); }

    public List<Item> getItems(String key) {
        List<Item> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(sp.getString(key, "[]"));
            for (int i = 0; i < a.length(); i++) out.add(Item.fromJson(a.getJSONObject(i)));
        } catch (Exception ignored) {}
        return out;
    }

    public void putItems(String key, List<Item> items) {
        JSONArray a = new JSONArray();
        for (Item it : items) a.put(it.toJson());
        sp.edit().putString(key, a.toString()).apply();
    }

    // 收藏
    public List<Item> favorites() { return getItems("favorites"); }
    public boolean isFav(Item it) {
        for (Item f : favorites()) if (f.id().equals(it.id())) return true;
        return false;
    }
    public boolean toggleFav(Item it) {
        List<Item> fav = favorites();
        for (int i = 0; i < fav.size(); i++) {
            if (fav.get(i).id().equals(it.id())) { fav.remove(i); putItems("favorites", fav); return false; }
        }
        fav.add(0, it.copy());
        putItems("favorites", fav);
        return true;
    }

    // 历史（带进度）
    public List<Item> history() { return getItems("history"); }
    public void addHistory(Item it, long progress) {
        List<Item> h = history();
        Item copy = it.copy();
        copy.progress = progress;
        copy.ts = System.currentTimeMillis();
        for (int i = 0; i < h.size(); i++) if (h.get(i).id().equals(copy.id())) { h.remove(i); break; }
        h.add(0, copy);
        while (h.size() > 200) h.remove(h.size() - 1);
        putItems("history", h);
    }
    public long progressOf(Item it) {
        for (Item h : history()) if (h.id().equals(it.id())) return h.progress;
        return 0;
    }
    public void clearHistory() { putItems("history", new ArrayList<>()); }

    // 分类缓存 / 自定义添加
    public List<Item> cache(String cat) { return getItems("cache_" + cat); }
    public void putCache(String cat, List<Item> items) {
        putItems("cache_" + cat, items);
        putLong("cache_ts_" + cat, System.currentTimeMillis());
    }
    public long cacheTs(String cat) { return getLong("cache_ts_" + cat, 0); }

    public List<Item> custom(String cat) { return getItems("custom_" + cat); }
    public void addCustom(Item it) {
        List<Item> c = custom(it.category);
        c.add(0, it.copy());
        putItems("custom_" + it.category, c);
    }

    // 下载区（本地文件）
    public List<Item> downloads() { return getItems("downloads"); }
    public void addDownload(Item it) {
        List<Item> d = downloads();
        for (int i = 0; i < d.size(); i++) if (d.get(i).url.equals(it.url)) { d.remove(i); break; }
        d.add(0, it.copy());
        putItems("downloads", d);
    }
    public void removeDownload(String path) {
        List<Item> d = downloads();
        for (int i = d.size() - 1; i >= 0; i--) if (d.get(i).url.equals(path)) d.remove(i);
        putItems("downloads", d);
    }

    // WebDAV 服务器：[{name,url,user,pass}]
    public JSONArray webdavServers() {
        try { return new JSONArray(sp.getString("webdav", "[]")); }
        catch (Exception e) { return new JSONArray(); }
    }
    public void addWebdav(String name, String url, String user, String pass) {
        JSONArray a = webdavServers();
        JSONObject o = new JSONObject();
        try { o.put("name", name); o.put("url", url); o.put("user", user); o.put("pass", pass); }
        catch (Exception ignored) {}
        a.put(o);
        sp.edit().putString("webdav", a.toString()).apply();
    }
    public void removeWebdav(int idx) {
        JSONArray a = webdavServers();
        JSONArray b = new JSONArray();
        for (int i = 0; i < a.length(); i++) if (i != idx) b.put(a.opt(i));
        sp.edit().putString("webdav", b.toString()).apply();
    }
}
