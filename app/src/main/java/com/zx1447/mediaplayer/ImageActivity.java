package com.zx1447.mediaplayer;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Bundle;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;

import java.util.ArrayList;
import java.util.List;

public class ImageActivity extends Activity {
    private List<Item> items = new ArrayList<>();
    private int index = 0;
    private ImageView img;
    private TextView info;
    private Button fav;
    private Store store;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new Store(this);
        try {
            JSONArray a = new JSONArray(getIntent().getStringExtra("items"));
            for (int i = 0; i < a.length(); i++) items.add(Item.fromJson(a.getJSONObject(i)));
            index = getIntent().getIntExtra("index", 0);
        } catch (Exception ignored) {}
        if (items.isEmpty()) { finish(); return; }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.BLACK);

        info = new TextView(this);
        info.setTextColor(Color.WHITE);
        info.setTextSize(14);
        info.setPadding(24, 18, 24, 8);
        root.addView(info);

        img = new ImageView(this);
        img.setScaleType(ImageView.ScaleType.FIT_CENTER);
        root.addView(img, new LinearLayout.LayoutParams(-1, 0, 1f));

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER);
        Button prev = btn("◀ 上一张");
        prev.setOnClickListener(v -> show(index - 1));
        fav = btn("♡ 收藏");
        fav.setOnClickListener(v -> {
            Item it = items.get(index);
            fav.setText(store.toggleFav(it) ? "♥ 已收藏" : "♡ 收藏");
        });
        Button next = btn("下一张 ▶");
        next.setOnClickListener(v -> show(index + 1));
        bar.addView(prev); bar.addView(fav); bar.addView(next);
        root.addView(bar);
        setContentView(root);

        GestureDetector gd = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                if (e1 == null || e2 == null) return false;
                float dx = e2.getX() - e1.getX();
                if (Math.abs(dx) > 120) { show(index + (dx < 0 ? 1 : -1)); return true; }
                return false;
            }
        });
        img.setOnTouchListener((v, e) -> gd.onTouchEvent(e));

        show(index);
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

    private void show(int i) {
        if (i < 0) i = items.size() - 1;
        if (i >= items.size()) i = 0;
        index = i;
        Item it = items.get(index);
        info.setText((index + 1) + "/" + items.size() + "  " + it.title
                + (it.author.isEmpty() ? "" : "\n作者：" + it.author)
                + "\n来源：" + it.source + "（左右滑切换）");
        fav.setText(store.isFav(it) ? "♥ 已收藏" : "♡ 收藏");
        store.addHistory(it, 0);
        img.setImageBitmap(null);
        new Thread(() -> {
            Bitmap bmp = Net.image(it.url);
            if (bmp == null && !it.thumb.isEmpty() && !it.thumb.equals(it.url)) bmp = Net.image(it.thumb);
            Bitmap finalBmp = bmp;
            runOnUiThread(() -> {
                if (finalBmp != null) img.setImageBitmap(finalBmp);
                else info.setText(info.getText() + "\n图片加载失败（源站挡抓取/直链过期）");
            });
        }).start();
    }
}
