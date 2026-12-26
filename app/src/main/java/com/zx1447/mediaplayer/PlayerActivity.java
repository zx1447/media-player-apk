package com.zx1447.mediaplayer;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.MediaController;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;

import java.util.HashMap;
import java.util.Map;

public class PlayerActivity extends Activity {
    private VideoView video;
    private Item item;
    private Store store;
    private boolean loop = false;
    private boolean prepared = false;
    private boolean retriedRelay = false;
    private String lastUrl = "";
    private int probeCode = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        store = new Store(this);
        try { item = Item.fromJson(new org.json.JSONObject(getIntent().getStringExtra("item"))); }
        catch (Exception e) { item = new Item(); }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.BLACK);

        TextView title = new TextView(this);
        title.setText(Uri.decode(item.title) + (item.author.isEmpty() ? "" : "\n作者：" + item.author) + "\n来源：" + item.source);
        title.setTextColor(Color.WHITE);
        title.setTextSize(15);
        title.setPadding(24, 20, 24, 12);
        root.addView(title);

        video = new VideoView(this);
        LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(-1, 0, 1f);
        vp.gravity = Gravity.CENTER;
        root.addView(video, vp);

        TextView status = new TextView(this);
        status.setTextColor(Color.parseColor("#AAAAAA"));
        status.setPadding(24, 8, 24, 8);
        status.setText("加载中…");
        root.addView(status);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER);
        Button fav = btn(store.isFav(item) ? "♥ 已收藏" : "♡ 收藏");
        fav.setOnClickListener(v -> fav.setText(store.toggleFav(item) ? "♥ 已收藏" : "♡ 收藏"));
        Button loopBtn = btn("循环：关");
        loopBtn.setOnClickListener(v -> { loop = !loop; loopBtn.setText(loop ? "循环：开" : "循环：关"); });
        Button full = btn("横屏");
        full.setOnClickListener(v -> setRequestedOrientation(
                getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
                        ? ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                        : ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE));
        Button retry = btn("重试");
        retry.setOnClickListener(v -> { retriedRelay = false; prepared = false; startPlayback(status); });
        bar.addView(retry);
        Button browser = btn("原站打开");
        browser.setOnClickListener(v -> {
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(item.url))); }
            catch (Exception e) { Toast.makeText(this, "打不开原站", Toast.LENGTH_SHORT).show(); }
        });
        bar.addView(fav); bar.addView(loopBtn); bar.addView(full); bar.addView(browser);
        root.addView(bar);
        setContentView(root);

        MediaController mc = new MediaController(this);
        mc.setAnchorView(video);
        video.setMediaController(mc);
        video.setOnPreparedListener(mp -> {
            prepared = true;
            status.setText("播放中（拖动进度条可快进）");
            long pos = store.progressOf(item);
            if (pos > 5000 && pos < mp.getDuration() - 5000) {
                video.seekTo((int) pos);
                Toast.makeText(this, "已续播到上次位置", Toast.LENGTH_SHORT).show();
            }
        });
        video.setOnCompletionListener(mp -> {
            store.addHistory(item, 0);
            if (loop) { video.seekTo(0); video.start(); }
            else status.setText("播放完成");
        });
        video.setOnErrorListener((mp, what, extra) -> {
            if (!retriedRelay && lastUrl != null && !lastUrl.isEmpty()) {
                retriedRelay = true;
                status.setText("直连播放失败，换中转重试…");
                play(lastUrl, true, status);
                return true;
            }
            String reason = "播放失败：错误码 " + what + "/" + extra
                    + (probeCode > 0 ? "，直链探活 HTTP " + probeCode : probeCode == -1 ? "，直链连不上（网络/代理问题）" : "")
                    + "。可能原因：直链过期、站方挡播放器、编码不支持、代理没开。";
            status.setText(reason);
            new android.app.AlertDialog.Builder(this)
                    .setTitle("播放失败")
                    .setMessage(reason)
                    .setPositiveButton("原站打开", (d, w) -> {
                        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(item.url))); }
                        catch (Exception e) { Toast.makeText(this, "打不开原站", Toast.LENGTH_SHORT).show(); }
                    })
                    .setNeutralButton("复制日志", (d, w) -> {
                        android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                        String log = reason + "\n标题：" + Uri.decode(item.title) + "\n链接：" + item.url
                                + "\n探活HTTP：" + probeCode + "\n内置代理：" + (Net.proxyEnabled ? "开" : "关（走系统网络/VPN）");
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("播放日志", log));
                        Toast.makeText(this, "日志已复制", Toast.LENGTH_SHORT).show();
                    })
                    .setNegativeButton("返回", (d, w) -> finish())
                    .show();
            return true;
        });

        store.addHistory(item, store.progressOf(item));
        startPlayback(status);
    }

    private Button btn(String s) {
        Button b = new Button(this);
        b.setText(s);
        b.setTextColor(Color.WHITE);
        b.setBackgroundColor(Color.parseColor("#222222"));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
        lp.setMargins(6, 6, 6, 12);
        b.setLayoutParams(lp);
        return b;
    }

    private void startPlayback(TextView status) {
        String url = item.url;
        if (url.startsWith("/") || url.startsWith("file://")) {
            // 下载区本地文件，离线直接播
            status.setText("本地文件播放中…");
            video.setVideoURI(Uri.parse(url.startsWith("/") ? "file://" + url : url));
            video.requestFocus();
            video.start();
            return;
        }
        boolean direct = url.contains(".mp4") || url.contains(".m3u8") || url.contains(".mkv") || url.contains(".webm");
        if (direct) {
            status.setText("正在连接视频…");
            new Thread(() -> {
                probeCode = Net.probe(url, item.extra);
                runOnUiThread(() -> {
                    status.setText(probeCode == 200 || probeCode == 206
                            ? "连接成功，加载中…" : "直链探活 HTTP " + probeCode + "，仍尝试播放…");
                    play(url, Net.proxyApplies(Uri.parse(url).getHost()), status);
                });
            }).start();
        } else {
            status.setText("解析直链中…");
            new Thread(() -> {
                String resolved = url.contains("filester.me/d/") ? Sources.filesterResolve(url) : Sources.iwaraResolve(url);
                runOnUiThread(() -> {
                    if (resolved != null) {
                        status.setText("解析成功，加载中…");
                        play(resolved, Net.proxyApplies(Uri.parse(resolved).getHost()), status);
                    } else {
                        status.setText("没解析到直链（站方挡抓取/需登录）");
                        new android.app.AlertDialog.Builder(this)
                                .setTitle("解析不到直链")
                                .setMessage("这个站挡抓取或需要登录，APP 里播不了。点「原站打开」去原站看，或把视频直链复制回来粘贴添加。开代理后重试也可能好。")
                                .setPositiveButton("原站打开", (d, w) -> {
                                    try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(item.url))); }
                                    catch (Exception e) { Toast.makeText(this, "打不开原站", Toast.LENGTH_SHORT).show(); }
                                })
                                .setNegativeButton("返回", (d, w) -> finish())
                                .show();
                    }
                });
            }).start();
        }
    }

    private void play(String url, boolean useRelay, TextView status) {
        lastUrl = url;
        Map<String, String> headers = new HashMap<>();
        headers.put("User-Agent", Net.UA);
        headers.put("Accept", "*/*");
        String host = Uri.parse(url).getHost();
        String ref = Net.refererFor(host);
        if (!ref.isEmpty()) headers.put("Referer", ref);
        if (!item.extra.isEmpty()) headers.put("Authorization", item.extra);
        try {
            if (useRelay) {
                // 本地中转：加 Referer/Range，代理开启时再走 SOCKS5 节点
                video.setVideoURI(Uri.parse(Relay.wrap(url, item.extra)));
            } else {
                video.setVideoURI(Uri.parse(url), headers);
            }
            video.requestFocus();
            video.start();
        } catch (Exception e) {
            status.setText("播放器启动失败：" + e.getMessage());
            Toast.makeText(this, "播放失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (prepared && video != null) {
            try { store.addHistory(item, video.getCurrentPosition()); } catch (Exception ignored) {}
            video.pause();
        }
    }
}
