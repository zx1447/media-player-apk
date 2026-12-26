package com.zx1447.mediaplayer;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.datasource.okhttp.OkHttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.ui.PlayerView;

import java.net.InetSocketAddress;
import java.net.Proxy;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;

public class PlayerActivity extends Activity {
    private PlayerView playerView;
    private ExoPlayer player;
    private Item item;
    private Store store;
    private TextView status;
    private boolean loop = false;
    private boolean prepared = false;
    private boolean resumed = false;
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

        playerView = new PlayerView(this);
        playerView.setBackgroundColor(Color.BLACK);
        playerView.setShutterBackgroundColor(Color.BLACK);
        playerView.setUseController(true);
        playerView.setControllerShowTimeoutMs(4000);
        LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(-1, 0, 1f);
        vp.gravity = Gravity.CENTER;
        root.addView(playerView, vp);

        status = new TextView(this);
        status.setTextColor(Color.parseColor("#AAAAAA"));
        status.setPadding(24, 8, 24, 8);
        status.setText("加载中…");
        root.addView(status);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER);
        Button retry = btn("重试");
        retry.setOnClickListener(v -> { retriedRelay = false; prepared = false; resumed = false; startPlayback(); });
        Button fav = btn(store.isFav(item) ? "♥ 已收藏" : "♡ 收藏");
        fav.setOnClickListener(v -> fav.setText(store.toggleFav(item) ? "♥ 已收藏" : "♡ 收藏"));
        Button loopBtn = btn("循环：关");
        loopBtn.setOnClickListener(v -> {
            loop = !loop;
            loopBtn.setText(loop ? "循环：开" : "循环：关");
            if (player != null) player.setRepeatMode(loop ? Player.REPEAT_MODE_ONE : Player.REPEAT_MODE_OFF);
        });
        Button full = btn("横屏");
        full.setOnClickListener(v -> setRequestedOrientation(
                getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
                        ? ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                        : ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE));
        Button browser = btn("原站打开");
        browser.setOnClickListener(v -> openOrigin());
        bar.addView(retry); bar.addView(fav); bar.addView(loopBtn); bar.addView(full); bar.addView(browser);
        root.addView(bar);
        setContentView(root);

        store.addHistory(item, store.progressOf(item));
        startPlayback();
    }

    private void openOrigin() {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(item.url))); }
        catch (Exception e) { Toast.makeText(this, "打不开原站", Toast.LENGTH_SHORT).show(); }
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

    private void startPlayback() {
        String url = item.url;
        if (url.startsWith("/") || url.startsWith("file://")) {
            status.setText("本地文件播放中…");
            play(url.startsWith("/") ? "file://" + url : url, false);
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
                    play(url, false);
                });
            }).start();
        } else {
            status.setText("解析直链中…");
            new Thread(() -> {
                String resolved = url.contains("filester.me/d/") ? Sources.filesterResolve(url) : Sources.iwaraResolve(url);
                runOnUiThread(() -> {
                    if (resolved != null) {
                        status.setText("解析成功，加载中…");
                        play(resolved, false);
                    } else {
                        status.setText("没解析到直链（站方挡抓取/需登录）");
                        new android.app.AlertDialog.Builder(this)
                                .setTitle("解析不到直链")
                                .setMessage("这个站挡抓取或需要登录，APP 里播不了。点「原站打开」去原站看，或把视频直链复制回来粘贴添加。开代理后重试也可能好。")
                                .setPositiveButton("原站打开", (d, w) -> openOrigin())
                                .setNegativeButton("返回", (d, w) -> finish())
                                .show();
                    }
                });
            }).start();
        }
    }

    // ExoPlayer 数据源：UA/Referer/Authorization 请求头 + Range 分段 + 跨协议重定向；
    // 内置代理适用于该站时走 SOCKS5，没填订阅则走系统网络（含系统 VPN）。
    private DataSource.Factory dataSourceFactory(String url) {
        Map<String, String> headers = new HashMap<>();
        headers.put("Accept", "*/*");
        headers.put("Accept-Encoding", "identity");
        String ref = Net.refererFor(Uri.parse(url).getHost());
        if (!ref.isEmpty()) headers.put("Referer", ref);
        if (!item.extra.isEmpty()) headers.put("Authorization", item.extra);
        if (Net.proxyApplies(Uri.parse(url).getHost())) {
            OkHttpClient client = new OkHttpClient.Builder()
                    .proxy(new Proxy(Proxy.Type.SOCKS, new InetSocketAddress("127.0.0.1", ProxyCore.SOCKS_PORT)))
                    .connectTimeout(20, TimeUnit.SECONDS)
                    .readTimeout(30, TimeUnit.SECONDS)
                    .followRedirects(true)
                    .followSslRedirects(true)
                    .build();
            return new OkHttpDataSource.Factory(client)
                    .setUserAgent(Net.UA)
                    .setDefaultRequestProperties(headers);
        }
        return new DefaultHttpDataSource.Factory()
                .setUserAgent(Net.UA)
                .setDefaultRequestProperties(headers)
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(20000)
                .setReadTimeoutMs(30000);
    }

    private void play(String url, boolean useRelay) {
        lastUrl = url;
        releasePlayer();
        try {
            String playUrl = useRelay ? Relay.wrap(url, item.extra) : url;
            // 中转模式：连本地 Relay（它负责请求头/Range/代理），数据源本身直连不走 SOCKS
            DataSource.Factory factory = useRelay
                    ? new DefaultHttpDataSource.Factory().setUserAgent(Net.UA)
                            .setAllowCrossProtocolRedirects(true)
                            .setConnectTimeoutMs(20000).setReadTimeoutMs(30000)
                    : dataSourceFactory(url);
            player = new ExoPlayer.Builder(this)
                    .setMediaSourceFactory(new DefaultMediaSourceFactory(factory))
                    .build();
            playerView.setPlayer(player);
            player.setRepeatMode(loop ? Player.REPEAT_MODE_ONE : Player.REPEAT_MODE_OFF);
            player.addListener(new Player.Listener() {
                @Override
                public void onPlaybackStateChanged(int state) {
                    if (state == Player.STATE_READY) {
                        prepared = true;
                        status.setText("播放中（点画面出进度条，可拖动快进）");
                        if (!resumed) {
                            resumed = true;
                            long pos = store.progressOf(item);
                            long dur = player.getDuration();
                            if (pos > 5000 && (dur <= 0 || pos < dur - 5000)) {
                                player.seekTo(pos);
                                Toast.makeText(PlayerActivity.this, "已续播到上次位置", Toast.LENGTH_SHORT).show();
                            }
                        }
                    } else if (state == Player.STATE_BUFFERING) {
                        status.setText("缓冲中…");
                    } else if (state == Player.STATE_ENDED) {
                        store.addHistory(item, 0);
                        status.setText("播放完成");
                    }
                }

                @Override
                public void onPlayerError(PlaybackException error) {
                    if (!retriedRelay && lastUrl != null && !lastUrl.isEmpty()
                            && !lastUrl.startsWith("/") && !lastUrl.startsWith("file://")) {
                        retriedRelay = true;
                        status.setText("直连播放失败，换本地中转重试…");
                        play(lastUrl, true);
                        return;
                    }
                    String reason = "播放失败：" + error.getErrorCodeName()
                            + (probeCode > 0 ? "，直链探活 HTTP " + probeCode : probeCode == -1 ? "，直链连不上（网络/代理问题）" : "")
                            + "。可能原因：直链过期、站方挡播放器、编码不支持、代理没开。";
                    status.setText(reason);
                    new android.app.AlertDialog.Builder(PlayerActivity.this)
                            .setTitle("播放失败")
                            .setMessage(reason)
                            .setPositiveButton("原站打开", (d, w) -> openOrigin())
                            .setNeutralButton("复制日志", (d, w) -> {
                                android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                                String log = reason + "\n标题：" + Uri.decode(item.title) + "\n链接：" + item.url
                                        + "\n探活HTTP：" + probeCode + "\n内置代理：" + (Net.proxyEnabled ? "开" : "关（走系统网络/VPN）")
                                        + "\n错误详情：" + error.getMessage();
                                cm.setPrimaryClip(android.content.ClipData.newPlainText("播放日志", log));
                                Toast.makeText(PlayerActivity.this, "日志已复制", Toast.LENGTH_SHORT).show();
                            })
                            .setNegativeButton("返回", (d, w) -> finish())
                            .show();
                }
            });
            player.setMediaItem(MediaItem.fromUri(Uri.parse(playUrl)));
            player.prepare();
            player.play();
        } catch (Exception e) {
            status.setText("播放器启动失败：" + e.getMessage());
            Toast.makeText(this, "播放失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void releasePlayer() {
        if (player != null) {
            try { player.release(); } catch (Exception ignored) {}
            player = null;
        }
        if (playerView != null) playerView.setPlayer(null);
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (prepared && player != null) {
            try { store.addHistory(item, player.getCurrentPosition()); } catch (Exception ignored) {}
            player.pause();
        }
    }

    @Override
    protected void onDestroy() {
        releasePlayer();
        super.onDestroy();
    }
}
