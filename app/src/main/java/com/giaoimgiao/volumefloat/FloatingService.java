package com.giaoimgiao.volumefloat;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 刘海式音量条：挂在屏幕顶部正中、状态栏下沿。
 *
 * 收起态：一条很小的浅色细横条（像个刘海/挖孔的把手），几乎不可见。
 * 展开态：向下滑出胶囊，「－」「＋」横排，点一下就注入一次真实音量键。
 *
 * 为什么放在状态栏下沿而不是压进状态栏：
 * 状态栏属于系统窗口，层级高于应用悬浮窗，压在里面的部分点不到，
 * 所以把手贴在它下沿——视觉上仍紧贴顶部，但完全可点。
 *
 * 3 秒无操作自动收回收起条。
 * 零日志、零轮询、零线程池；除了写 su 管道，全部在主线程一次完成。
 */
public class FloatingService extends Service {

    static volatile boolean ALIVE = false;

    private static final String CH_ID = "vf";
    private static final int NOTIF_ID = 1001;

    private static final long IDLE_COLLAPSE_MS = 3000L;
    private static final int LONG_PRESS_DELAY = 350;
    private static final int REPEAT_RATE = 90;
    private static final int SLOP = 12;

    private WindowManager wm;
    private WindowManager.LayoutParams lp;
    private LinearLayout panel;     // 展开态胶囊
    private View bar;               // 收起态细条
    private LinearLayout barHolder; // 细条的可点容器
    private LinearLayout root;
    private final Handler h = new Handler(Looper.getMainLooper());

    private boolean collapsed;
    private float density;
    private int statusBarH;

    private final Runnable autoCollapse = new Runnable() {
        @Override
        public void run() {
            if (!collapsed) setCollapsed(true);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        startForeground(NOTIF_ID, buildNotification());
        wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        density = getResources().getDisplayMetrics().density;
        statusBarH = statusBarHeight();
        build();
        ALIVE = true;
        h.postDelayed(autoCollapse, IDLE_COLLAPSE_MS);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && "stop".equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        return START_STICKY;
    }

    /** 状态栏高度（资源里通常有，没有就退回 24dp 估算） */
    private int statusBarHeight() {
        int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
        if (id > 0) {
            int px = getResources().getDimensionPixelSize(id);
            if (px > 0) return px;
        }
        return dp(24);
    }

    // ---------------- 视图 ----------------

    private void build() {
        int key = dp(44);
        int pad = dp(4);

        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);

        // === 展开态：横排胶囊 ===
        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.HORIZONTAL);
        panel.setGravity(Gravity.CENTER);
        panel.setPadding(pad, pad, pad, pad);

        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setShape(GradientDrawable.RECTANGLE);
        pillBg.setCornerRadius(dp(25));
        pillBg.setColor(0xE61F2430);
        pillBg.setStroke(Math.max(1, dp(1)), 0x40FFFFFF);
        panel.setBackground(pillBg);

        TextView minus = makeKey("－", key);
        TextView plus = makeKey("＋", key);
        LinearLayout.LayoutParams kp = new LinearLayout.LayoutParams(key, key);
        kp.leftMargin = dp(2);
        kp.rightMargin = dp(2);
        minus.setLayoutParams(kp);
        plus.setLayoutParams(kp);
        panel.addView(minus);
        panel.addView(plus);

        bindKey(minus, KeyInjector.VOLUME_DOWN);
        bindKey(plus, KeyInjector.VOLUME_UP);

        // === 收起态：小把手（比头发丝略粗，保证摸得到） ===
        bar = new View(this);
        GradientDrawable line = new GradientDrawable();
        line.setShape(GradientDrawable.RECTANGLE);
        line.setCornerRadius(dp(3));
        line.setColor(0x4DFFFFFF);
        bar.setBackground(line);

        // 2dp 的可视细条，外面用透明 padding 撑出足够手指点到的区域
        barHolder = new LinearLayout(this);
        barHolder.setGravity(Gravity.CENTER_HORIZONTAL);
        barHolder.setPadding(0, dp(8), 0, dp(12));
        barHolder.addView(bar, new LinearLayout.LayoutParams(dp(44), Math.max(2, dp(2f))));
        barHolder.setVisibility(View.GONE);
        barHolder.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setCollapsed(false);
            }
        });

        root.addView(panel);
        root.addView(barHolder);

        lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lp.y = statusBarH;      // 紧贴状态栏下沿

        try {
            wm.addView(root, lp);
        } catch (Throwable t) {
            stopSelf();
        }
    }

    private TextView makeKey(String label, int size) {
        TextView tv = new TextView(this);
        tv.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        tv.setText(label);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(20);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        GradientDrawable seg = new GradientDrawable();
        seg.setShape(GradientDrawable.RECTANGLE);
        seg.setCornerRadius(dp(22));
        seg.setColor(0x1AFFFFFF);
        tv.setBackground(seg);
        return tv;
    }

    // ---------------- 收起 / 展开 ----------------

    private void setCollapsed(boolean toCollapsed) {
        if (collapsed == toCollapsed) return;
        collapsed = toCollapsed;
        if (toCollapsed) {
            panel.setVisibility(View.GONE);
            barHolder.setVisibility(View.VISIBLE);
            h.removeCallbacks(autoCollapse);
        } else {
            barHolder.setVisibility(View.GONE);
            panel.setVisibility(View.VISIBLE);
            scheduleCollapse();
        }
        try {
            wm.updateViewLayout(root, lp);
        } catch (Throwable ignored) {
        }
    }

    private void scheduleCollapse() {
        h.removeCallbacks(autoCollapse);
        h.postDelayed(autoCollapse, IDLE_COLLAPSE_MS);
    }

    // ---------------- 按键 ----------------

    private void bindKey(final TextView key, final int keyCode) {
        key.setOnTouchListener(new View.OnTouchListener() {
            private float downX;
            private boolean repeatFired;
            private boolean cancelled;

            private final Runnable repeater = new Runnable() {
                @Override
                public void run() {
                    repeatFired = true;
                    KeyInjector.send(keyCode);
                    h.postDelayed(this, REPEAT_RATE);
                }
            };

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        repeatFired = false;
                        cancelled = false;
                        downX = e.getRawX();
                        key.setAlpha(0.5f);
                        h.removeCallbacks(autoCollapse);      // 操作中不收起
                        h.postDelayed(repeater, LONG_PRESS_DELAY);
                        return true;

                    case MotionEvent.ACTION_MOVE:
                        // 顶部不做拖动，横向滑开就取消连发
                        if (Math.abs(e.getRawX() - downX) > SLOP) {
                            cancelled = true;
                            h.removeCallbacks(repeater);
                            key.setAlpha(1f);
                        }
                        return true;

                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        key.setAlpha(1f);
                        h.removeCallbacks(repeater);
                        if (!cancelled && !repeatFired) {
                            KeyInjector.send(keyCode);        // 单击 = 一次按键
                        }
                        scheduleCollapse();                   // 松手后重新计时
                        return true;
                }
                return false;
            }
        });
    }

    private int dp(float v) {
        return Math.max(1, (int) (v * density));
    }

    // ---------------- 通知 ----------------

    private Notification buildNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            NotificationChannel ch = new NotificationChannel(CH_ID, "悬浮条",
                    NotificationManager.IMPORTANCE_MIN);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
        PendingIntent pi = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        return new Notification.Builder(this, CH_ID)
                .setContentTitle("音量悬浮条")
                .setContentText("顶部小横条，点一下展开")
                .setSmallIcon(android.R.drawable.ic_lock_silent_mode_off)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }

    @Override
    public void onDestroy() {
        ALIVE = false;
        h.removeCallbacksAndMessages(null);
        try {
            if (root != null) wm.removeView(root);
        } catch (Throwable ignored) {
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}