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
        title.setText(item.title + (item.author.isEmpty() ? "" : "\n作者：" + item.author) + "\n来源：" + item.source);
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
            status.setText("播放失败（直链可能过期/被挡），点「原站打开」试试");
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
            play(url);
        } else {
            status.setText("解析直链中…");
            new Thread(() -> {
                String resolved = Sources.iwaraResolve(url);
                runOnUiThread(() -> {
                    if (resolved != null) {
                        status.setText("解析成功，加载中…");
                        play(resolved);
                    } else {
                        status.setText("没解析到直链（站方挡抓取/需登录），点「原站打开」看，或复制直链到列表区粘贴添加");
                    }
                });
            }).start();
        }
    }

    private void play(String url) {
        Map<String, String> headers = new HashMap<>();
        headers.put("User-Agent", Net.UA);
        if (!item.extra.isEmpty()) headers.put("Authorization", item.extra);
        String host = Uri.parse(url).getHost();
        if (Net.proxyApplies(host)) {
            // 播放器不支持代理，走本地中转（中转再走 SOCKS5 节点）
            video.setVideoURI(Uri.parse(Relay.wrap(url, item.extra)));
        } else {
            video.setVideoURI(Uri.parse(url), headers);
        }
        video.requestFocus();
        video.start();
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
