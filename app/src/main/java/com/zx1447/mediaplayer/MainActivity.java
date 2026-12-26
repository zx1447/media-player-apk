package com.zx1447.mediaplayer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.GridView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends Activity {
    private static final String[] CATS = {"视频", "iwara全部", "HMV", "里番", "MMD", "filester", "写真", "Cosplay", "真人", "下载", "网盘", "代理", "喜欢", "历史"};
    private static final long AUTO_REFRESH_MS = 14 * 60_000L; // 每14分钟自动更新
    private final android.os.Handler autoHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable autoTask = new Runnable() {
        @Override public void run() {
            if (isAutoCat(cat)) refreshCurrent();
            autoHandler.postDelayed(this, AUTO_REFRESH_MS);
        }
    };

    private boolean isAutoCat(String c) {
        return c.equals("iwara全部") || c.equals("HMV") || c.equals("写真")
                || c.equals("Cosplay") || c.equals("真人");
    }

    private String lastUpdateText(String c) {
        long ts = store.cacheTs(c);
        if (ts <= 0) return "";
        return "｜上次更新 " + new java.text.SimpleDateFormat("HH:mm", java.util.Locale.CHINA).format(new java.util.Date(ts));
    }
    private Store store;
    private String cat = "视频";
    private boolean newestFirst = true;
    private List<Item> all = new ArrayList<>();      // 当前区全部
    private List<Item> shown = new ArrayList<>();    // 搜索过滤后
    private ItemAdapter adapter;
    private TextView status;
    private EditText search;
    private Button sortBtn;
    private LinearLayout tabs;
    private LinearLayout subTabs;
    private LinearLayout bottomNav;
    private GridView grid;
    private String group = "视频";
    // 网盘浏览状态
    private String davUrl = null;
    private String davAuth = "";
    private String davName = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new Store(this);
        newestFirst = store.getBool("newest_first", true);
        Net.proxyOnlyForeign = store.getBool("proxy_only_foreign", true);
        Net.proxyEnabled = store.getBool("proxy_enabled", false);
        if (Net.proxyEnabled) {
            new Thread(() -> {
                List<ProxyCore.Node> nodes = loadNodes();
                int sel = (int) store.getLong("proxy_selected", -1);
                if (sel >= 0 && sel < nodes.size()) ProxyCore.start(this, nodes.get(sel));
                else Net.proxyEnabled = false;
            }).start();
        }
        Downloads.onUpdate = () -> runOnUiThread(() -> {
            if (cat.equals("下载")) showDownloads(false);
        });
        buildUi();
        autoHandler.postDelayed(autoTask, AUTO_REFRESH_MS);
        if (!store.getBool("age_ok", false)) {
            new AlertDialog.Builder(this)
                    .setTitle("年龄确认")
                    .setMessage("本应用包含成年人内容，仅限 18 岁以上使用。继续即表示你已成年。")
                    .setCancelable(false)
                    .setPositiveButton("我已成年，进入", (d, w) -> { store.putBool("age_ok", true); selectCat(cat, true); })
                    .setNegativeButton("退出", (d, w) -> finish())
                    .show();
        } else {
            selectCat(cat, true);
        }
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.BLACK);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(12), dp(10), dp(12), dp(4));
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_launcher);
        header.addView(icon, new LinearLayout.LayoutParams(dp(44), dp(44)));
        TextView title = new TextView(this);
        title.setText("  媒体播放器");
        title.setTextColor(Color.WHITE);
        title.setTextSize(20);
        header.addView(title);
        root.addView(header);

        subTabs = new LinearLayout(this);
        subTabs.setOrientation(LinearLayout.HORIZONTAL);
        subTabs.setPadding(dp(8), dp(4), dp(8), dp(2));
        root.addView(subTabs);

        LinearLayout searchRow = new LinearLayout(this);
        searchRow.setOrientation(LinearLayout.HORIZONTAL);
        searchRow.setPadding(dp(10), dp(4), dp(10), dp(2));
        search = new EditText(this);
        search.setHint("搜索本区资源（标题/作者/来源）");
        search.setSingleLine(true);
        search.setTextColor(Color.WHITE);
        search.setHintTextColor(Color.parseColor("#777777"));
        search.setBackgroundColor(Color.parseColor("#1A1A1A"));
        search.setPadding(dp(12), dp(8), dp(12), dp(8));
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) { applyFilter(); }
            public void afterTextChanged(Editable s) {}
        });
        searchRow.addView(search, new LinearLayout.LayoutParams(0, dp(46), 1f));
        root.addView(searchRow);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setPadding(dp(8), dp(4), dp(8), dp(4));
        Button scanAll = smallBtn("一键扫描更新全部区");
        scanAll.setBackgroundColor(Color.parseColor("#8E6BC8"));
        scanAll.setOnClickListener(v -> scanAllCategories());
        btnRow.addView(scanAll, new LinearLayout.LayoutParams(0, dp(44), 1f));
        Button refresh = smallBtn("刷新本区");
        refresh.setOnClickListener(v -> refreshCurrent());
        btnRow.addView(refresh, new LinearLayout.LayoutParams(0, dp(44), 1f));
        root.addView(btnRow);

        status = new TextView(this);
        status.setTextColor(Color.parseColor("#999999"));
        status.setTextSize(12);
        status.setPadding(dp(14), dp(2), dp(14), dp(6));
        root.addView(status);

        GridView list = new GridView(this);
        list.setNumColumns(2);
        list.setHorizontalSpacing(dp(6));
        list.setVerticalSpacing(dp(6));
        list.setPadding(dp(6), dp(6), dp(6), dp(6));
        grid = list;
        list.setBackgroundColor(Color.BLACK);
        adapter = new ItemAdapter();
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, pos, id) -> onItemClick(shown.get(pos)));
        list.setOnItemLongClickListener((parent, view, pos, id) -> { onItemLongClick(shown.get(pos)); return true; });
        TextView empty = new TextView(this);
        empty.setText("本区暂无内容\n点「刷新」或「一键扫描」抓取\n状态栏会报每个来源通不通");
        empty.setTextColor(Color.parseColor("#888888"));
        empty.setTextSize(16);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(dp(24), dp(60), dp(24), dp(24));
        root.addView(empty, new LinearLayout.LayoutParams(-1, 0, 1f));
        list.setEmptyView(empty);
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1f));

        bottomNav = new LinearLayout(this);
        bottomNav.setOrientation(LinearLayout.HORIZONTAL);
        bottomNav.setBackgroundColor(Color.parseColor("#111111"));
        bottomNav.setPadding(dp(6), dp(6), dp(6), dp(10));
        String[] groups = {"视频", "图片", "网盘", "下载", "我的"};
        for (String g : groups) {
            Button b = new Button(this);
            b.setText(g);
            b.setTag(g);
            b.setMinWidth(0); b.setMinimumWidth(0); b.setMinHeight(0); b.setMinimumHeight(0);
            b.setTextSize(16); b.setPadding(dp(2), dp(10), dp(2), dp(10));
            b.setOnClickListener(v -> selectGroup(g));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(52), 1f);
            lp.setMargins(dp(3), 0, dp(3), 0);
            bottomNav.addView(b, lp);
        }
        root.addView(bottomNav);
        setContentView(root);
    }

    private Button smallBtn(String s) {
        Button b = new Button(this);
        b.setText(s);
        b.setTextColor(Color.WHITE);
        b.setBackgroundColor(Color.parseColor("#222222"));
        b.setMinWidth(0); b.setMinimumWidth(0); b.setMinHeight(0); b.setMinimumHeight(0);
        b.setTextSize(14); b.setPadding(dp(2), dp(6), dp(2), dp(6));
        b.setSingleLine(true);
        return b;
    }

    private String[] subsOf(String g) {
        switch (g) {
            case "视频": return new String[]{"视频", "iwara全部", "HMV", "里番", "MMD", "filester"};
            case "图片": return new String[]{"写真", "Cosplay", "真人"};
            case "我的": return new String[]{"喜欢", "历史", "设置"};
            default: return new String[0];
        }
    }

    private String groupOf(String c) {
        for (String s : subsOf("视频")) if (s.equals(c)) return "视频";
        for (String s : subsOf("图片")) if (s.equals(c)) return "图片";
        for (String s : subsOf("我的")) if (s.equals(c)) return "我的";
        if (c.equals("代理")) return "我的";
        return c; // 网盘 / 下载
    }

    private void selectGroup(String g) {
        group = g;
        String[] subs = subsOf(g);
        selectCat(subs.length > 0 ? subs[0] : g, false);
    }

    private void paintTabs() {
        group = groupOf(cat);
        if (bottomNav != null) {
            for (int i = 0; i < bottomNav.getChildCount(); i++) {
                Button b = (Button) bottomNav.getChildAt(i);
                boolean on = group.equals(b.getTag());
                b.setBackgroundColor(Color.parseColor(on ? "#8E6BC8" : "#222222"));
                b.setTextColor(Color.WHITE);
            }
        }
        if (subTabs != null) {
            subTabs.removeAllViews();
            String[] subs = subsOf(group);
            subTabs.setVisibility(subs.length > 0 ? View.VISIBLE : View.GONE);
            for (String c : subs) {
                Button b = new Button(this);
                b.setText(c);
                b.setMinWidth(0); b.setMinimumWidth(0); b.setMinHeight(0); b.setMinimumHeight(0);
                b.setTextSize(14); b.setPadding(dp(2), dp(8), dp(2), dp(8));
                b.setSingleLine(true);
                boolean on = cat.equals(c);
                b.setBackgroundColor(Color.parseColor(on ? "#8E6BC8" : "#222222"));
                b.setTextColor(Color.WHITE);
                b.setOnClickListener(v -> selectCat(c, false));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(44), 1f);
                lp.setMargins(dp(3), 0, dp(3), 0);
                subTabs.addView(b, lp);
            }
        }
    }

    private void selectCat(String c, boolean first) {
        cat = c;
        davUrl = null;
        paintTabs();
        search.setText("");
        if (cat.equals("喜欢")) {
            all = store.favorites();
            status.setText("我的喜欢 " + all.size() + " 条（点爱心取消）");
            applyFilter();
        } else if (cat.equals("历史")) {
            all = store.history();
            status.setText("历史记录 " + all.size() + " 条（长按可清空）");
            applyFilter();
        } else if (cat.equals("下载")) {
            showDownloads(true);
        } else if (cat.equals("网盘")) {
            showDrives();
        } else if (cat.equals("设置")) {
            showSettings();
        } else if (cat.equals("代理")) {
            showProxy();
        } else {
            List<Item> cached = store.cache(cat);
            if (Sources.isImageCat(cat)) cached.removeIf(Sources::isConventionItem);
            List<Item> custom = store.custom(cat);
            all = new ArrayList<>(custom);
            all.addAll(cached);
            long age = System.currentTimeMillis() - store.cacheTs(cat);
            boolean autoCat = isAutoCat(cat);
            if (cached.isEmpty() || (autoCat && age > AUTO_REFRESH_MS)) {
                status.setText("正在扫描 " + cat + " …" + lastUpdateText(cat));
                applyFilter();
                refreshCurrent();
            } else {
                status.setText(cat + " " + all.size() + " 条" + lastUpdateText(cat)
                        + (autoCat ? "（每14分钟自动更新）" : "（点刷新重扫）"));
                applyFilter();
            }
        }
    }

    private void refreshCurrent() {
        if (cat.equals("喜欢") || cat.equals("历史")) { selectCat(cat, false); return; }
        if (cat.equals("下载")) { showDownloads(true); return; }
        if (cat.equals("网盘")) {
            if (davUrl != null) browseDav(davUrl); else showDrives();
            return;
        }
        if (cat.equals("设置")) { showSettings(); return; }
        if (cat.equals("代理")) { showProxy(); return; }
        String keyword = search.getText().toString().trim();
        status.setText("正在扫描 " + cat + (keyword.isEmpty() ? "" : "（关键词：" + keyword + "）") + " …");
        String fetchCat = cat;
        new Thread(() -> {
            Sources.Result r = Sources.fetch(fetchCat, keyword);
            runOnUiThread(() -> {
                if (!fetchCat.equals(cat)) return;
                if (!r.items.isEmpty()) store.putCache(cat, r.items);
                List<Item> merged = new ArrayList<>(store.custom(cat));
                List<Item> showItems = r.items.isEmpty() ? store.cache(cat) : r.items;
                if (Sources.isImageCat(cat)) showItems.removeIf(Sources::isConventionItem);
                merged.addAll(showItems);
                all = merged;
                status.setText(cat + " " + all.size() + " 条" + lastUpdateText(cat) + "｜" + r.status);
                applyFilter();
            });
        }).start();
    }

    private void tagDialog() {
        String[] tags = {"全部", "里番", "无码", "中文字幕", "巨乳", "NTR", "纯爱", "催眠", "人妻", "女教师", "妹妹", "JK", "触手", "异世界", "MMD", "HMV", "Cosplay", "写真", "真人"};
        new AlertDialog.Builder(this)
                .setTitle("选择标签筛选（hanime1/iwara 等按标签扫）")
                .setItems(tags, (d, w) -> {
                    search.setText(tags[w].equals("全部") ? "" : tags[w]);
                    refreshCurrent();
                })
                .show();
    }

    private boolean scanningAll = false;

    private void scanAllCategories() {
        if (scanningAll) { Toast.makeText(this, "正在扫描中…", Toast.LENGTH_SHORT).show(); return; }
        scanningAll = true;
        String[] cats = {"视频", "iwara全部", "HMV", "里番", "MMD", "filester", "写真", "Cosplay", "真人"};
        status.setText("一键扫描更新开始，共 " + cats.length + " 个区…");
        new Thread(() -> {
            StringBuilder summary = new StringBuilder();
            int totalNew = 0;
            for (int i = 0; i < cats.length; i++) {
                String c = cats[i];
                int progress = i + 1;
                runOnUiThread(() -> status.setText("一键扫描中 " + progress + "/" + cats.length + "：正在更新「" + c + "」…"));
                java.util.Set<String> before = new java.util.HashSet<>();
                for (Item it : store.cache(c)) before.add(it.url);
                Sources.Result r = Sources.fetch(c, "");
                int added = 0;
                if (!r.items.isEmpty()) {
                    for (Item it : r.items) if (!before.contains(it.url)) added++;
                    store.putCache(c, r.items);
                }
                totalNew += added;
                summary.append(c).append("：").append(r.items.size()).append("条")
                        .append(added > 0 ? "（新增" + added + "）" : "")
                        .append("｜").append(r.status).append("\n");
            }
            int finalNew = totalNew;
            runOnUiThread(() -> {
                scanningAll = false;
                status.setText("一键扫描完成，共新增 " + finalNew + " 条" + lastUpdateText(cat));
                new AlertDialog.Builder(this)
                        .setTitle("一键扫描更新完成（新增 " + finalNew + " 条）")
                        .setMessage(summary.toString())
                        .setPositiveButton("好", (d, w) -> selectCat(cat, false))
                        .show();
                selectCat(cat, false);
            });
        }).start();
    }

    private void applyFilter() {
        String q = search == null ? "" : search.getText().toString().trim().toLowerCase();
        shown = new ArrayList<>();
        for (Item it : all) {
            if (q.isEmpty() || it.title.toLowerCase().contains(q)
                    || it.author.toLowerCase().contains(q) || it.source.toLowerCase().contains(q)) {
                shown.add(it);
            }
        }
        shown.sort(Comparator.comparingLong((Item it) -> it.ts));
        if (newestFirst) java.util.Collections.reverse(shown);
        if (grid != null) {
            boolean media = !(cat.equals("网盘") || cat.equals("设置") || cat.equals("代理"));
            grid.setNumColumns(media ? 2 : 1);
        }
        if (adapter != null) adapter.notifyDataSetChanged();
    }

    private void onItemClick(Item it) {
        switch (it.type) {
            case "image": {
                List<Item> imgs = new ArrayList<>();
                int idx = 0;
                for (Item x : shown) if (x.type.equals("image")) { if (x == it) idx = imgs.size(); imgs.add(x); }
                JSONArray a = new JSONArray();
                for (Item x : imgs) a.put(x.toJson());
                Intent i = new Intent(this, ImageActivity.class);
                i.putExtra("items", a.toString());
                i.putExtra("index", idx);
                startActivity(i);
                break;
            }
            case "drive":
                driveDialog(it);
                break;
            case "server": {
                // extra = name|url|user|pass
                String[] p = it.extra.split("\\|", -1);
                davName = p[0];
                davAuth = "Basic " + Base64.encodeToString((p[2] + ":" + p[3]).getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
                browseDav(p[1]);
                break;
            }
            case "folder":
                browseDav(it.url);
                break;
            case "setting_action":
                settingAction(it.extra);
                break;
            case "proxy_action":
                proxyAction(it.extra);
                break;
            case "node":
                selectNode(Integer.parseInt(it.extra));
                break;
            default: { // video / page
                Toast.makeText(this, "正在打开播放器…", Toast.LENGTH_SHORT).show();
                Intent i = new Intent(this, PlayerActivity.class);
                i.putExtra("item", it.toJson().toString());
                startActivity(i);
            }
        }
    }

    private void onItemLongClick(Item it) {
        if (it.type.equals("node")) {
            int idx = Integer.parseInt(it.extra);
            new AlertDialog.Builder(this).setTitle(it.title)
                    .setItems(new String[]{"选用并启动", "删除这个节点"}, (d, w) -> {
                        if (w == 0) selectNode(idx);
                        else {
                            List<String> raw = loadNodeRaws();
                            if (idx < raw.size()) raw.remove(idx);
                            saveNodeRaws(raw);
                            showProxy();
                        }
                    }).show();
            return;
        }
        if (cat.equals("历史")) {
            new AlertDialog.Builder(this).setTitle("清空历史记录？")
                    .setPositiveButton("清空", (d, w) -> { store.clearHistory(); selectCat(cat, false); })
                    .setNegativeButton("取消", null).show();
            return;
        }
        List<String> opts = new ArrayList<>();
        if (it.type.equals("downloading")) opts.add("取消下载");
        if (cat.equals("下载") && (it.url.startsWith("/") || it.url.startsWith("file://"))) opts.add("删除这个文件");
        if ((it.type.equals("video") || it.type.equals("image")) && it.url.startsWith("http")) opts.add("下载到下载区");
        opts.add(store.isFav(it) ? "取消收藏" : "收藏");
        if (!it.authorUrl.isEmpty()) opts.add("作者主页：" + it.author);
        opts.add("原站打开");
        if (it.type.equals("server")) opts.add("删除这个网盘");
        new AlertDialog.Builder(this)
                .setTitle(it.title)
                .setItems(opts.toArray(new String[0]), (d, w) -> {
                    String o = opts.get(w);
                    if (o.equals("取消下载")) {
                        for (Downloads.Task t : Downloads.TASKS) if (t.url.equals(it.extra)) t.cancelled = true;
                        Toast.makeText(this, "正在取消…", Toast.LENGTH_SHORT).show();
                    }
                    else if (o.equals("删除这个文件")) {
                        new java.io.File(it.url.replace("file://", "")).delete();
                        store.removeDownload(it.url);
                        showDownloads(true);
                        Toast.makeText(this, "已删除", Toast.LENGTH_SHORT).show();
                    }
                    else if (o.equals("下载到下载区")) startDownload(it.url, it.title, it.extra.startsWith("Basic ") ? it.extra : "");
                    else if (o.contains("收藏")) { store.toggleFav(it); adapter.notifyDataSetChanged(); }
                    else if (o.startsWith("作者主页")) openUrl(it.authorUrl);
                    else if (o.equals("原站打开")) openUrl(it.url);
                    else if (o.equals("删除这个网盘")) {
                        String[] p = it.extra.split("\\|", -1);
                        store.removeWebdav(Integer.parseInt(p[4]));
                        showDrives();
                    }
                }).show();
    }

    private void openUrl(String url) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); }
        catch (Exception e) { Toast.makeText(this, "打不开链接", Toast.LENGTH_SHORT).show(); }
    }

    // ---------- 下载区 ----------
    private void showDownloads(boolean announce) {
        all = new ArrayList<>();
        long now = System.currentTimeMillis();
        Item add = new Item("＋ 粘贴直链下载", "", "", "粘贴视频/图片直链，自动下载到这里", "drive", cat, now + 1000);
        add.extra = "add_download";
        all.add(add);
        int idx = 0;
        for (Downloads.Task t : Downloads.active()) {
            Item it = new Item(t.name, t.path.isEmpty() ? t.url : t.path,
                    t.type.equals("image") ? t.url : "", t.progressText(), "downloading", cat, now - idx++);
            it.extra = t.url;
            all.add(it);
        }
        List<Item> done = store.downloads();
        // 清掉文件已被删的记录
        List<Item> alive = new ArrayList<>();
        for (Item it : done) {
            if (new java.io.File(it.url.replace("file://", "")).exists()) alive.add(it);
            else store.removeDownload(it.url);
        }
        all.addAll(alive);
        int active = Downloads.active().size();
        status.setText("下载区：" + alive.size() + " 个已下载（离线可播/看图，长按删除）"
                + (active > 0 ? "｜" + active + " 个下载中" : "")
                + "｜文件存手机本地，走代理设置");
        applyFilter();
    }

    private void downloadDialog() {
        EditText et = new EditText(this);
        et.setHint("粘贴视频/图片直链 https://…");
        et.setTextColor(Color.WHITE);
        // 剪贴板有链接自动填
        try {
            android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip().getItemCount() > 0) {
                CharSequence clip = cm.getPrimaryClip().getItemAt(0).coerceToText(this);
                if (clip != null && clip.toString().trim().startsWith("http")) et.setText(clip.toString().trim());
            }
        } catch (Exception ignored) {}
        new AlertDialog.Builder(this)
                .setTitle("链接下载到下载区")
                .setView(et)
                .setPositiveButton("开始下载", (d, w) -> {
                    String url = et.getText().toString().trim();
                    if (!url.startsWith("http")) { Toast.makeText(this, "粘贴 http 直链", Toast.LENGTH_SHORT).show(); return; }
                    startDownload(url, "", "");
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void startDownload(String url, String title, String auth) {
        Downloads.start(this, url, title, auth);
        Toast.makeText(this, "开始下载，去下载区看进度", Toast.LENGTH_SHORT).show();
        selectCat("下载", false);
    }

    private void addLinkDialog() {
        EditText et = new EditText(this);
        et.setHint("粘贴视频/图片直链，或 fileditch/filester 相册链接");
        et.setTextColor(Color.WHITE);
        new AlertDialog.Builder(this)
                .setTitle("添加直链到「" + cat + "」")
                .setView(et)
                .setPositiveButton("添加", (d, w) -> {
                    String url = et.getText().toString().trim();
                    if (url.isEmpty()) return;
                    if (url.contains("fileditchalbums") || url.contains("filester.me/f/")) {
                        status.setText("正在抓取相册…");
                        new Thread(() -> {
                            String targetCat = cat.equals("网盘") || cat.equals("喜欢") || cat.equals("历史") ? "视频" : cat;
                            Sources.Result r = url.contains("filester.me/f/")
                                    ? Sources.filester(url, targetCat)
                                    : Sources.fileditch(url, targetCat);
                            runOnUiThread(() -> {
                                for (Item it : r.items) store.addCustom(it);
                                status.setText(r.status);
                                selectCat(cat, false);
                            });
                        }).start();
                        return;
                    }
                    String low = url.toLowerCase();
                    boolean img = low.contains(".jpg") || low.contains(".png") || low.contains(".webp") || low.contains(".jpeg");
                    Item it = new Item(url.substring(url.lastIndexOf('/') + 1), url, img ? url : "",
                            "手动添加", img ? "image" : "video",
                            (cat.equals("网盘") || cat.equals("喜欢") || cat.equals("历史")) ? "视频" : cat,
                            System.currentTimeMillis());
                    store.addCustom(it);
                    Toast.makeText(this, "已添加", Toast.LENGTH_SHORT).show();
                    selectCat(cat, false);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ---------- 设置区 ----------
    private void showSettings() {
        all = new ArrayList<>();
        long now = System.currentTimeMillis();
        String[][] rows = {
            {"粘贴直链添加", "视频/图片直链或 fileditch/filester 相册链接", "add_link"},
            {"链接下载到下载区", "粘贴直链自动下载", "download"},
            {"一键扫描更新全部区", "立即抓取所有分类", "scan_all"},
            {"网盘对接：谷歌网盘", "连接说明 / WebDAV 中转", "drive_google"},
            {"网盘对接：微软 OneDrive", "授权说明 / WebDAV 中转", "drive_onedrive"},
            {"网盘对接：移动云盘", "WebDAV 地址在移动云盘设置里看", "drive_mobile"},
            {"网盘对接：PikPak", "WebDAV 地址在 PikPak 设置里看", "drive_pikpak"},
            {"添加 WebDAV 网盘", "地址/账号/密码", "add_webdav"},
            {"代理订阅 / 节点", "导入订阅、粘贴节点、测试出口（没填就走系统网络/VPN）", "proxy"},
            {"排序：" + (newestFirst ? "最新在前" : "最旧在前"), "点这里切换最新/最旧", "sort"},
            {"标签筛选", "里番/无码/中文字幕等标签", "tags"},
        };
        for (int i = 0; i < rows.length; i++) {
            Item it = new Item(rows[i][0], "", "", rows[i][1], "setting_action", cat, now - i);
            it.extra = rows[i][2];
            all.add(it);
        }
        status.setText("设置：直链、下载、网盘对接、代理订阅都在这里");
        applyFilter();
    }

    private void settingAction(String a) {
        switch (a) {
            case "add_link": addLinkDialog(); break;
            case "download": downloadDialog(); break;
            case "scan_all": scanAllCategories(); break;
            case "add_webdav": webdavForm(""); break;
            case "proxy": selectCat("代理", false); break;
            case "sort":
                newestFirst = !newestFirst;
                store.putBool("newest_first", newestFirst);
                showSettings();
                break;
            case "tags": tagDialog(); break;
            case "drive_google": driveDialog(new Item("谷歌网盘 Google Drive", "", "", "", "drive", cat, 0)); break;
            case "drive_onedrive": driveDialog(new Item("微软 OneDrive", "", "", "", "drive", cat, 0)); break;
            case "drive_mobile": driveDialog(new Item("移动云盘", "", "", "", "drive", cat, 0)); break;
            case "drive_pikpak": driveDialog(new Item("PikPak", "", "", "", "drive", cat, 0)); break;
        }
    }

    // ---------- 网盘 ----------
    private void showDrives() {
        all = new ArrayList<>();
        long now = System.currentTimeMillis();
        all.add(new Item("谷歌网盘 Google Drive", "", "", "点按钮连接", "drive", cat, now));
        all.add(new Item("微软 OneDrive", "", "", "点按钮授权连接", "drive", cat, now));
        all.add(new Item("移动云盘", "", "", "点按钮连接", "drive", cat, now - 1));
        all.add(new Item("PikPak", "", "", "点按钮连接", "drive", cat, now - 2));
        JSONArray servers = store.webdavServers();
        for (int i = 0; i < servers.length(); i++) {
            JSONObject o = servers.optJSONObject(i);
            if (o == null) continue;
            Item it = new Item("WebDAV：" + o.optString("name"), o.optString("url"), "",
                    o.optString("url"), "server", cat, now - 10 - i);
            it.extra = o.optString("name") + "|" + o.optString("url") + "|" + o.optString("user") + "|" + o.optString("pass") + "|" + i;
            all.add(it);
        }
        Item add = new Item("＋ 添加 WebDAV 网盘", "", "", "地址/账号/密码", "drive", cat, 1);
        add.extra = "add_webdav";
        all.add(add);
        status.setText("网盘：点谷歌/移动/PikPak 连接，或添加 WebDAV（长按已添加的网盘可删除）");
        applyFilter();
    }

    private void driveDialog(Item it) {
        if (it.extra.equals("add_webdav")) { webdavForm(""); return; }
        if (it.extra.equals("add_download")) { downloadDialog(); return; }
        String msg;
        if (it.title.contains("OneDrive")) {
            new AlertDialog.Builder(this)
                    .setTitle("微软 OneDrive")
                    .setMessage("点「去微软授权」会打开微软官方登录页授权。\n\n说明：微软要求应用在 Azure 注册后才能拿到授权令牌直接读文件，本应用还没注册 Azure 应用，所以授权后暂时不能直接在本应用里列文件；先用 WebDAV 中转把 OneDrive 转成 WebDAV 地址填进来，就能浏览播放。不填任何配置的一键直连等 Azure 注册好再开通，界面不会假装已连通。")
                    .setPositiveButton("去微软授权", (d, w) -> openUrl("https://onedrive.live.com/login/"))
                    .setNeutralButton("添加 WebDAV", (d, w) -> webdavForm(""))
                    .setNegativeButton("知道了", null)
                    .show();
            return;
        }
        if (it.title.contains("谷歌")) {
            msg = "谷歌网盘没有给这类应用开放一键授权登录。\n\n可用办法：用支持 WebDAV 的中转服务把谷歌网盘转成 WebDAV 地址，再点「＋ 添加 WebDAV 网盘」填进去，就能在本应用里浏览播放。";
        } else if (it.title.contains("移动")) {
            msg = "移动云盘没有开放第三方一键授权登录。\n\n可用办法：在移动云盘里开启 WebDAV（会员功能，设置里能看到地址/账号/密码），再点「＋ 添加 WebDAV 网盘」填进去浏览播放。";
        } else {
            msg = "PikPak 没有开放第三方一键授权登录。\n\n可用办法：PikPak 会员有 WebDAV 功能，在 PikPak 设置里查看 WebDAV 地址/账号/密码，再点「＋ 添加 WebDAV 网盘」填进去浏览播放。";
        }
        new AlertDialog.Builder(this)
                .setTitle(it.title)
                .setMessage(msg)
                .setPositiveButton("去添加 WebDAV", (d, w) -> webdavForm(""))
                .setNegativeButton("知道了", null)
                .show();
    }

    private void webdavForm(String presetUrl) {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), dp(8), dp(20), dp(8));
        EditText name = field(form, "备注名（如 PikPak）");
        EditText url = field(form, "WebDAV 地址 https://…");
        url.setText(presetUrl);
        EditText user = field(form, "账号");
        EditText pass = field(form, "密码");
        pass.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        new AlertDialog.Builder(this)
                .setTitle("添加 WebDAV 网盘")
                .setView(form)
                .setPositiveButton("保存并连接", (d, w) -> {
                    String u = url.getText().toString().trim();
                    if (u.isEmpty()) { Toast.makeText(this, "地址不能为空", Toast.LENGTH_SHORT).show(); return; }
                    if (!u.endsWith("/")) u += "/";
                    store.addWebdav(name.getText().toString().trim().isEmpty() ? "网盘" : name.getText().toString().trim(),
                            u, user.getText().toString().trim(), pass.getText().toString());
                    showDrives();
                    Toast.makeText(this, "已保存，点它浏览", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private EditText field(LinearLayout parent, String hint) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setSingleLine(true);
        parent.addView(et);
        return et;
    }

    private void browseDav(String url) {
        davUrl = url;
        status.setText("正在打开网盘目录…");
        new Thread(() -> {
            try {
                Map<String, String> headers = new HashMap<>();
                headers.put("Authorization", davAuth);
                headers.put("Depth", "1");
                headers.put("Content-Type", "application/xml; charset=utf-8");
                String body = "<?xml version=\"1.0\"?><propfind xmlns=\"DAV:\"><prop><displayname/><resourcetype/><getcontentlength/></prop></propfind>";
                Net.Resp resp = Net.request("PROPFIND", url, headers, body);
                List<Item> items = new ArrayList<>();
                if (resp.code == 207 || resp.code == 200) {
                    Matcher m = Pattern.compile("<[^>]*:?response[^>]*>(.*?)</[^>]*:?response>", Pattern.DOTALL).matcher(resp.body);
                    boolean first = true;
                    long now = System.currentTimeMillis();
                    int idx = 0;
                    while (m.find()) {
                        String block = m.group(1);
                        Matcher hm = Pattern.compile("<[^>]*:?href[^>]*>(.*?)</[^>]*:?href>", Pattern.DOTALL).matcher(block);
                        if (!hm.find()) continue;
                        String href = Net.unescape(hm.group(1).trim());
                        if (first) { first = false; continue; } // 当前目录本身
                        boolean isDir = block.contains("collection");
                        String full = href.startsWith("http") ? href : originOf(url) + href;
                        String name = href;
                        try { name = URLDecoder.decode(href, "UTF-8"); } catch (Exception ignored) {}
                        name = name.replaceAll("/+$", "");
                        name = name.substring(name.lastIndexOf('/') + 1);
                        String low = name.toLowerCase();
                        String type = isDir ? "folder"
                                : (low.endsWith(".jpg") || low.endsWith(".png") || low.endsWith(".webp") || low.endsWith(".jpeg") || low.endsWith(".gif")) ? "image"
                                : "video";
                        Item it = new Item((isDir ? "📁 " : "") + name, full, type.equals("image") ? full : "",
                                davName + "·WebDAV", type, "网盘", now - idx++);
                        it.extra = davAuth;
                        items.add(it);
                    }
                }
                int code = resp.code;
                runOnUiThread(() -> {
                    all = items;
                    status.setText(items.isEmpty()
                            ? "网盘目录为空或连接失败（HTTP " + code + "），检查地址/账号/密码"
                            : davName + "：" + items.size() + " 项（点文件夹进入，视频直接播）");
                    applyFilter();
                });
            } catch (Exception e) {
                runOnUiThread(() -> status.setText("网盘连接失败：" + e.getMessage()));
            }
        }).start();
    }

    private String originOf(String url) {
        try {
            java.net.URL u = new java.net.URL(url);
            return u.getProtocol() + "://" + u.getHost() + (u.getPort() > 0 ? ":" + u.getPort() : "");
        } catch (Exception e) { return ""; }
    }

    @Override
    public void onBackPressed() {
        if (cat.equals("网盘") && davUrl != null) {
            String parent = davUrl.replaceAll("/[^/]+/?$", "/");
            if (parent.length() > 10 && !parent.equals(davUrl)) { browseDav(parent); return; }
            davUrl = null;
            showDrives();
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        autoHandler.removeCallbacks(autoTask);
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (cat.equals("喜欢") || cat.equals("历史")) selectCat(cat, false);
        else if (adapter != null) adapter.notifyDataSetChanged();
    }

    // ---------- 代理（自带梯子：用户自己的节点） ----------
    private List<String> loadNodeRaws() {
        List<String> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(store.getStr("proxy_nodes", "[]"));
            for (int i = 0; i < a.length(); i++) out.add(a.optString(i));
        } catch (Exception ignored) {}
        return out;
    }

    private void saveNodeRaws(List<String> raw) {
        JSONArray a = new JSONArray();
        for (String s : raw) a.put(s);
        store.putStr("proxy_nodes", a.toString());
    }

    private List<ProxyCore.Node> loadNodes() {
        List<ProxyCore.Node> out = new ArrayList<>();
        for (String s : loadNodeRaws()) {
            ProxyCore.Node n = ProxyCore.parseNode(s);
            if (n != null) out.add(n);
        }
        return out;
    }

    private void showProxy() {
        all = new ArrayList<>();
        long now = System.currentTimeMillis();
        int sel = (int) store.getLong("proxy_selected", -1);
        List<ProxyCore.Node> nodes = loadNodes();
        String state = Net.proxyEnabled && ProxyCore.isRunning() ? "代理运行中"
                : Net.proxyEnabled ? "代理已开启但核心未运行（点节点重开）" : "代理未开启";
        Item head = new Item(state + (sel >= 0 && sel < nodes.size() ? "：" + nodes.get(sel).label() : ""),
                "", "", "抓取和播放走你的节点", "proxy_action", cat, now);
        head.extra = "power";
        all.add(head);
        Item foreign = new Item("仅外站走代理：" + (Net.proxyOnlyForeign ? "开（iwara/fileditch 等）" : "关（全部走代理）"),
                "", "", "点这里切换", "proxy_action", cat, now - 1);
        foreign.extra = "foreign";
        all.add(foreign);
        Item sub = new Item("导入订阅链接", "", "", "粘贴订阅地址自动拉节点", "proxy_action", cat, now - 2);
        sub.extra = "sub";
        all.add(sub);
        Item paste = new Item("粘贴单个节点", "", "", "vless/trojan/ss/vmess/hysteria2/tuic/socks", "proxy_action", cat, now - 3);
        paste.extra = "paste";
        all.add(paste);
        Item test = new Item("测试代理（查出口 IP）", "", "", "走代理请求一次", "proxy_action", cat, now - 4);
        test.extra = "test";
        all.add(test);
        for (int i = 0; i < nodes.size(); i++) {
            ProxyCore.Node n = nodes.get(i);
            Item it = new Item((i == sel ? "● " : "○ ") + n.label(), n.raw, "",
                    n.server + ":" + n.port + (n.note.isEmpty() ? "" : " · " + n.note), "node", cat, now - 10 - i);
            it.extra = String.valueOf(i);
            all.add(it);
        }
        status.setText("代理：导入你自己的订阅/节点，点节点启动。支持 vless/trojan/ss/vmess/hysteria2/tuic/socks/http，长按节点删除");
        applyFilter();
    }

    private void proxyAction(String action) {
        switch (action) {
            case "power": {
                if (Net.proxyEnabled) {
                    Net.proxyEnabled = false;
                    store.putBool("proxy_enabled", false);
                    new Thread(ProxyCore::stop).start();
                    Toast.makeText(this, "代理已关", Toast.LENGTH_SHORT).show();
                    showProxy();
                } else {
                    int sel = (int) store.getLong("proxy_selected", -1);
                    if (sel < 0) Toast.makeText(this, "先导入并点一个节点", Toast.LENGTH_SHORT).show();
                    else selectNode(sel);
                }
                break;
            }
            case "foreign":
                Net.proxyOnlyForeign = !Net.proxyOnlyForeign;
                store.putBool("proxy_only_foreign", Net.proxyOnlyForeign);
                showProxy();
                break;
            case "sub": {
                EditText et = new EditText(this);
                et.setHint("订阅链接 https://…");
                et.setTextColor(Color.WHITE);
                new AlertDialog.Builder(this).setTitle("导入订阅").setView(et)
                        .setPositiveButton("导入", (d, w) -> {
                            String url = et.getText().toString().trim();
                            if (url.isEmpty()) return;
                            status.setText("正在拉订阅…");
                            new Thread(() -> {
                                try {
                                    Net.Resp resp = Net.get(url);
                                    List<ProxyCore.Node> nodes = ProxyCore.parseSubscription(resp.body);
                                    runOnUiThread(() -> {
                                        if (nodes.isEmpty()) {
                                            status.setText("订阅没解析到节点（HTTP " + resp.code + "）");
                                        } else {
                                            List<String> raw = loadNodeRaws();
                                            for (ProxyCore.Node n : nodes) if (!raw.contains(n.raw)) raw.add(n.raw);
                                            saveNodeRaws(raw);
                                            status.setText("导入 " + nodes.size() + " 个节点，点一个启动");
                                            showProxy();
                                        }
                                    });
                                } catch (Exception e) {
                                    runOnUiThread(() -> status.setText("拉订阅失败：" + e.getMessage()));
                                }
                            }).start();
                        })
                        .setNegativeButton("取消", null).show();
                break;
            }
            case "paste": {
                EditText et = new EditText(this);
                et.setHint("vless://… 或 trojan://… 一行一个可多行");
                et.setTextColor(Color.WHITE);
                new AlertDialog.Builder(this).setTitle("粘贴节点").setView(et)
                        .setPositiveButton("添加", (d, w) -> {
                            List<ProxyCore.Node> nodes = ProxyCore.parseSubscription(et.getText().toString());
                            if (nodes.isEmpty()) { Toast.makeText(this, "没解析到节点", Toast.LENGTH_SHORT).show(); return; }
                            List<String> raw = loadNodeRaws();
                            for (ProxyCore.Node n : nodes) if (!raw.contains(n.raw)) raw.add(n.raw);
                            saveNodeRaws(raw);
                            showProxy();
                        })
                        .setNegativeButton("取消", null).show();
                break;
            }
            case "test": {
                if (!Net.proxyEnabled) { Toast.makeText(this, "先启动代理", Toast.LENGTH_SHORT).show(); return; }
                status.setText("测试中…");
                new Thread(() -> {
                    try {
                        // 临时强制走代理查出口
                        boolean oldOnly = Net.proxyOnlyForeign;
                        Net.proxyOnlyForeign = false;
                        Net.Resp resp = Net.get("https://api.ipify.org?format=json");
                        Net.proxyOnlyForeign = oldOnly;
                        runOnUiThread(() -> status.setText("出口 IP：" + resp.body.trim() + "（HTTP " + resp.code + "）"));
                    } catch (Exception e) {
                        runOnUiThread(() -> status.setText("代理测试失败：" + e.getMessage()));
                    }
                }).start();
                break;
            }
        }
    }

    private void selectNode(int idx) {
        List<ProxyCore.Node> nodes = loadNodes();
        if (idx < 0 || idx >= nodes.size()) return;
        ProxyCore.Node node = nodes.get(idx);
        if (!node.supported) {
            Toast.makeText(this, "这个节点不支持：" + node.note, Toast.LENGTH_LONG).show();
            return;
        }
        store.putLong("proxy_selected", idx);
        status.setText("正在启动代理核心…");
        new Thread(() -> {
            String result = ProxyCore.start(this, node);
            boolean ok = ProxyCore.isRunning();
            Net.proxyEnabled = ok;
            store.putBool("proxy_enabled", ok);
            runOnUiThread(() -> {
                status.setText(result);
                showProxy();
                status.setText(result);
            });
        }).start();
    }

    // ---------- 列表 ----------
    private class ItemAdapter extends BaseAdapter {
        public int getCount() { return shown.size(); }
        public Object getItem(int pos) { return shown.get(pos); }
        public long getItemId(int pos) { return pos; }

        public View getView(int pos, View convert, ViewGroup parent) {
            Item it = shown.get(pos);
            boolean media = it.type.equals("video") || it.type.equals("image") || it.type.equals("page");
            LinearLayout row = new LinearLayout(MainActivity.this);
            row.setOrientation(media ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
            row.setGravity(media ? Gravity.TOP : Gravity.CENTER_VERTICAL);
            row.setBackgroundColor(Color.parseColor("#141414"));
            row.setPadding(dp(6), dp(6), dp(6), dp(8));

            ImageView thumb = new ImageView(MainActivity.this);
            thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            thumb.setBackgroundColor(Color.parseColor("#1A1A1A"));
            if (media) row.addView(thumb, new LinearLayout.LayoutParams(-1, dp(120)));
            else if (!it.thumb.isEmpty()) row.addView(thumb, new LinearLayout.LayoutParams(dp(56), dp(56)));
            thumb.setImageResource(R.drawable.ic_launcher);
            if (!it.thumb.isEmpty()) {
                String thumbUrl = it.thumb;
                thumb.setTag(thumbUrl);
                new Thread(() -> {
                    Bitmap bmp = Net.image(thumbUrl);
                    if (bmp != null) runOnUiThread(() -> {
                        if (thumbUrl.equals(thumb.getTag())) thumb.setImageBitmap(bmp);
                    });
                }).start();
            }

            LinearLayout texts = new LinearLayout(MainActivity.this);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.setPadding(dp(4), dp(6), dp(4), 0);
            TextView t = new TextView(MainActivity.this);
            t.setText(Uri.decode(it.title));
            t.setTextColor(Color.WHITE);
            t.setTextSize(14);
            t.setMaxLines(2);
            texts.addView(t);
            TextView meta = new TextView(MainActivity.this);
            StringBuilder sb = new StringBuilder();
            sb.append(it.type.equals("image") ? "图片" : it.type.equals("folder") ? "文件夹" : it.type.equals("downloading") ? "下载中" : it.type.equals("drive") || it.type.equals("server") ? "网盘" : it.type.equals("setting_action") ? "设置" : it.type.equals("proxy_action") || it.type.equals("node") ? "代理" : "视频");
            if (!it.author.isEmpty()) sb.append(" · 作者 ").append(it.author);
            if (!it.source.isEmpty()) sb.append(" · ").append(it.source);
            meta.setText(sb.toString());
            meta.setTextColor(Color.parseColor("#999999"));
            meta.setTextSize(11);
            meta.setMaxLines(2);
            texts.addView(meta);
            if (media) row.addView(texts);
            else row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));

            if (media) {
                Button heart = new Button(MainActivity.this);
                heart.setText(store.isFav(it) ? "♥ 喜欢" : "♡ 喜欢");
                heart.setTextColor(Color.parseColor("#FF5C8A"));
                heart.setTextSize(13);
                heart.setBackgroundColor(Color.TRANSPARENT);
                heart.setFocusable(false);
                heart.setMinWidth(0); heart.setMinimumWidth(0); heart.setMinHeight(0); heart.setMinimumHeight(0);
                heart.setPadding(dp(4), dp(2), dp(4), dp(2));
                heart.setOnClickListener(v -> {
                    boolean fav = store.toggleFav(it);
                    heart.setText(fav ? "♥ 喜欢" : "♡ 喜欢");
                    Toast.makeText(MainActivity.this, fav ? "已收藏到喜欢" : "已取消收藏", Toast.LENGTH_SHORT).show();
                    if (cat.equals("喜欢")) selectCat(cat, false);
                });
                row.addView(heart, new LinearLayout.LayoutParams(-2, dp(36)));
            }
            return row;
        }
    }
}
