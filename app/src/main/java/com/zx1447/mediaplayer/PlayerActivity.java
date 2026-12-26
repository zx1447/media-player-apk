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
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.datasource.okhttp.OkHttpDataSource;
import androidx.media3.exoplayer.DefaultLoadControl;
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
    private String lastUrl = "";
    private int probeCode = 0;
    private Net.Probe probe;
    // 换路重试：0=直连 1=本地Relay(自动路由) 2=Relay反路由(直连<->内置代理)
    private int[] attempts = {0, 1, 2};
    private int attemptIdx = 0;
    private boolean readyThisAttempt = false;
    private long savedPos = 0;
    private final StringBuilder attemptLog = new StringBuilder();
    private final android.os.Handler handler = new android.os.Handler(android.os.Looper.getMainLooper());
    private Runnable watchdog;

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
        retry.setOnClickListener(v -> { prepared = false; resumed = false; savedPos = 0; startPlayback(); });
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
        attemptIdx = 0;
        attemptLog.setLength(0);
        String url = item.url;
        if (url.startsWith("/") || url.startsWith("file://")) {
            status.setText("本地文件播放中…");
            attempts = new int[]{0};
            lastUrl = url.startsWith("/") ? "file://" + url : url;
            playAttempt();
            return;
        }
        boolean direct = url.contains(".mp4") || url.contains(".m3u8") || url.contains(".mkv") || url.contains(".webm");
        if (direct) {
            probeAndPlay(url);
        } else {
            status.setText("解析直链中…");
            new Thread(() -> {
                String resolved = url.contains("filester.me/d/") ? Sources.filesterResolve(url) : Sources.iwaraResolve(url);
                runOnUiThread(() -> {
                    if (resolved != null) probeAndPlay(resolved);
                    else {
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

    // 先探活看 Range 支持：206=直连优先；200忽略Range/连不上/403=Relay优先（合成206/换路由）
    private void probeAndPlay(String url) {
        lastUrl = url;
        status.setText("正在连接视频…");
        new Thread(() -> {
            probe = Net.probeInfo(url, item.extra);
            probeCode = probe.code;
            runOnUiThread(() -> {
                attempts = probeCode == 206 ? new int[]{0, 1, 2} : new int[]{1, 0, 2};
                attemptIdx = 0;
                status.setText(probe.describe() + "，加载中…");
                playAttempt();
            });
        }).start();
    }

    private String modeName(int mode) {
        if (mode == 0) return "直连";
        if (mode == 1) return "本地中转";
        return Net.proxyApplies(Uri.parse(lastUrl).getHost()) ? "中转·强制直连" : "中转·强制内置代理";
    }

    private void playAttempt() {
        readyThisAttempt = false;
        int mode = attempts[attemptIdx];
        attemptLog.append("尝试").append(attemptIdx + 1).append(":").append(modeName(mode)).append(" ");
        if (attemptIdx > 0) status.setText("换路重试 " + (attemptIdx + 1) + "/" + attempts.length + "（" + modeName(mode) + "）…");
        play(lastUrl, mode);
        armWatchdog(25000, "缓冲25秒没开始");
    }

    // 缓冲看门狗：一直 00:00 缓冲不报错时，超时自动换下一条路，不再无限等
    private void armWatchdog(long ms, String reason) {
        cancelWatchdog();
        watchdog = () -> nextAttempt(reason);
        handler.postDelayed(watchdog, ms);
    }

    private void cancelWatchdog() {
        if (watchdog != null) { handler.removeCallbacks(watchdog); watchdog = null; }
    }

    private void nextAttempt(String reason) {
        cancelWatchdog();
        if (player != null) {
            try { long pos = player.getCurrentPosition(); if (pos > 0) savedPos = pos; } catch (Exception ignored) {}
        }
        attemptLog.append("[").append(reason).append("] ");
        if (attemptIdx + 1 < attempts.length) {
            attemptIdx++;
            // filester 直链 token 绑 IP：换路由前重新解析，避免旧 token 在新 IP 上失效
            if (item.url.contains("filester.me/d/")) {
                status.setText(reason + "，重新解析直链换路…");
                new Thread(() -> {
                    String resolved = Sources.filesterResolve(item.url);
                    runOnUiThread(() -> { if (resolved != null) lastUrl = resolved; playAttempt(); });
                }).start();
            } else {
                status.setText(reason + "，换路重试…");
                playAttempt();
            }
        } else {
            failDialog(reason);
        }
    }

    private String detailLog(String reason) {
        return reason + "\n标题：" + Uri.decode(item.title) + "\n链接：" + item.url
                + "\n" + (probe != null ? probe.describe() : "未探活")
                + "\n尝试记录：" + attemptLog
                + "\n" + Relay.lastLog
                + "\n内置代理：" + (Net.proxyEnabled ? "开" : "关（走系统网络/VPN）")
                + "\n缓冲进度：" + (player != null ? player.getBufferedPercentage() + "% 位置" + player.getCurrentPosition() + "ms" : "无播放器");
    }

    private void failDialog(String reason) {
        cancelWatchdog();
        String msg = "几条路都试了（直连/中转/反路由）：" + reason
                + (probe != null ? "。" + probe.describe() : "")
                + "。可能原因：站方限速/挡播放器、代理或VPN线路不通、编码不支持。日志复制发我看。";
        status.setText(msg);
        new android.app.AlertDialog.Builder(this)
                .setTitle("播放失败")
                .setMessage(msg)
                .setPositiveButton("原站打开", (d, w) -> openOrigin())
                .setNeutralButton("复制日志", (d, w) -> {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("播放日志", detailLog(reason)));
                    Toast.makeText(this, "日志已复制", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("返回", (d, w) -> finish())
                .show();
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
                    .connectTimeout(12, TimeUnit.SECONDS)
                    .readTimeout(15, TimeUnit.SECONDS)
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
                .setConnectTimeoutMs(15000)
                .setReadTimeoutMs(30000);
    }

    private void play(String url, int mode) {
        lastUrl = url;
        boolean useRelay = mode != 0;
        releasePlayer();
        try {
            int relayMode = mode == 2 ? (Net.proxyApplies(Uri.parse(url).getHost()) ? 0 : 1) : -1;
            String playUrl = useRelay ? Relay.wrap(url, item.extra, relayMode) : url;
            // 中转模式：连本地 Relay（它负责请求头/Range/代理），数据源本身直连不走 SOCKS
            DataSource.Factory factory = useRelay
                    ? new DefaultHttpDataSource.Factory().setUserAgent(Net.UA)
                            .setAllowCrossProtocolRedirects(true)
                            .setConnectTimeoutMs(20000).setReadTimeoutMs(60000)
                    : dataSourceFactory(url);
            player = new ExoPlayer.Builder(this)
                    .setMediaSourceFactory(new DefaultMediaSourceFactory(factory))
                    .setLoadControl(new DefaultLoadControl.Builder()
                            .setBufferDurationsMs(15000, 50000, 1500, 3000)
                            .build())
                    .build();
            playerView.setPlayer(player);
            player.setRepeatMode(loop ? Player.REPEAT_MODE_ONE : Player.REPEAT_MODE_OFF);
            player.addListener(new Player.Listener() {
                @Override
                public void onPlaybackStateChanged(int state) {
                    if (state == Player.STATE_READY) {
                        prepared = true;
                        readyThisAttempt = true;
                        cancelWatchdog();
                        status.setText("播放中（点画面出进度条，可拖动快进）");
                        if (!resumed) {
                            resumed = true;
                            long pos = savedPos > 0 ? savedPos : store.progressOf(item);
                            long dur = player.getDuration();
                            if (pos > 5000 && (dur <= 0 || pos < dur - 5000)) {
                                player.seekTo(pos);
                                Toast.makeText(PlayerActivity.this, "已续播到上次位置", Toast.LENGTH_SHORT).show();
                            }
                        }
                    } else if (state == Player.STATE_BUFFERING) {
                        status.setText(readyThisAttempt ? "缓冲中…（30秒不好自动换路）" : "缓冲中…（25秒没开始自动换路）");
                        if (readyThisAttempt) armWatchdog(30000, "播放中缓冲30秒");
                    } else if (state == Player.STATE_ENDED) {
                        store.addHistory(item, 0);
                        status.setText("播放完成");
                    }
                }

                @Override
                public void onPlayerError(PlaybackException error) {
                    attemptLog.append("错误:").append(error.getErrorCodeName()).append(" ");
                    if (lastUrl != null && (lastUrl.startsWith("/") || lastUrl.startsWith("file://"))) {
                        failDialog("本地文件播放错误 " + error.getErrorCodeName());
                        return;
                    }
                    nextAttempt("播放错误 " + error.getErrorCodeName());
                }
            });
            // 强制容器类型：上游 Content-Type 乱给(text/html/octet-stream)时也按 mp4 解析，不靠嗅探猜
            String low = url.toLowerCase();
            String mime = low.contains(".mkv") ? MimeTypes.VIDEO_MATROSKA
                    : low.contains(".webm") ? MimeTypes.VIDEO_WEBM
                    : low.contains(".m3u8") ? MimeTypes.APPLICATION_M3U8
                    : MimeTypes.VIDEO_MP4;
            player.setMediaItem(new MediaItem.Builder().setUri(Uri.parse(playUrl)).setMimeType(mime).build());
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
        cancelWatchdog();
        if (prepared && player != null) {
            try { store.addHistory(item, player.getCurrentPosition()); } catch (Exception ignored) {}
            player.pause();
        }
    }

    @Override
    protected void onDestroy() {
        cancelWatchdog();
        releasePlayer();
        super.onDestroy();
    }
}
