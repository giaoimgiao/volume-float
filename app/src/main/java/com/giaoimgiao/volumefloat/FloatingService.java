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
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 悬浮条：一个胶囊里上下两格，「＋」「－」。
 * 每格被点一下 = 注入一次真实音量键；按住 = 连发；按住上下拖动 = 移动悬浮条。
 * 音量条 UI 完全交给系统（触发的是实体音量键，系统自己会弹原生面板）。
 */
public class FloatingService extends Service {

    /** 入口页读的运行状态 */
    static volatile boolean ALIVE = false;

    private static final String CH_ID = "vf";
    private static final int NOTIF_ID = 1001;

    private static final int LONG_PRESS_DELAY = 350;  // 按住多久开始连发
    private static final int REPEAT_RATE = 90;        // 连发间隔
    private static final int SLOP = 14;               // 超过这个位移算拖动

    private WindowManager wm;
    private LinearLayout pill;
    private WindowManager.LayoutParams lp;
    private final Handler h = new Handler(Looper.getMainLooper());
    private Vibrator vib;

    @Override
    public void onCreate() {
        super.onCreate();
        startForeground(NOTIF_ID, buildNotification());
        vib = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
        wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        buildPill();
        ALIVE = true;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && "stop".equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        return START_STICKY;
    }

    // ---------------- 悬浮条 ----------------

    private void buildPill() {
        float d = getResources().getDisplayMetrics().density;
        int inner = (int) (44 * d);
        int pad = (int) (3 * d);

        pill = new LinearLayout(this);
        pill.setOrientation(LinearLayout.VERTICAL);
        pill.setPadding(pad, pad, pad, pad);

        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(25 * d);
        bg.setColor(0xCC1F2430);
        bg.setStroke(Math.max(1, (int) d), 0x40FFFFFF);
        pill.setBackground(bg);

        TextView up = makeKey("＋", d, inner);
        TextView down = makeKey("－", d, inner);
        pill.addView(up);
        pill.addView(down);

        bindKey(up, KeyInjector.VOLUME_UP);
        bindKey(down, KeyInjector.VOLUME_DOWN);

        lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        int sw = getResources().getDisplayMetrics().widthPixels;
        int sh = getResources().getDisplayMetrics().heightPixels;
        lp.x = sw - (int) (66 * d);
        lp.y = sh / 3;

        try {
            wm.addView(pill, lp);
            // 首帧后按真实尺寸重新吸附一次
            pill.post(new Runnable() {
                @Override
                public void run() {
                    snapToEdge();
                }
            });
        } catch (Throwable t) {
            stopSelf();
        }
    }

    private TextView makeKey(String label, float d, int size) {
        TextView tv = new TextView(this);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(size, size);
        tv.setLayoutParams(p);
        tv.setText(label);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(19);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        GradientDrawable seg = new GradientDrawable();
        seg.setShape(GradientDrawable.RECTANGLE);
        seg.setCornerRadius(22 * d);
        seg.setColor(0x14FFFFFF);
        tv.setBackground(seg);
        return tv;
    }

    /** 每格的触摸：点=一次按键，长按=连发，拖动=移动悬浮条 */
    private void bindKey(final TextView key, final int keyCode) {
        key.setOnTouchListener(new View.OnTouchListener() {
            private float downRawX, downRawY;
            private int winX, winY;
            private boolean dragging;
            private boolean repeatFired;

            private final Runnable repeater = new Runnable() {
                @Override
                public void run() {
                    if (!dragging) {
                        repeatFired = true;
                        fire(keyCode);
                        h.postDelayed(this, REPEAT_RATE);
                    }
                }
            };

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        dragging = false;
                        repeatFired = false;
                        downRawX = e.getRawX();
                        downRawY = e.getRawY();
                        winX = lp.x;
                        winY = lp.y;
                        key.setAlpha(0.5f);
                        h.postDelayed(repeater, LONG_PRESS_DELAY);
                        return true;

                    case MotionEvent.ACTION_MOVE: {
                        float dx = e.getRawX() - downRawX;
                        float dy = e.getRawY() - downRawY;
                        if (!dragging && (Math.abs(dx) > SLOP || Math.abs(dy) > SLOP)) {
                            dragging = true;
                            repeatFired = false;
                            h.removeCallbacks(repeater);
                            key.setAlpha(1f);
                        }
                        if (dragging) {
                            lp.x = winX + (int) dx;
                            lp.y = winY + (int) dy;
                            safeUpdate();
                        }
                        return true;
                    }

                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL: {
                        key.setAlpha(1f);
                        h.removeCallbacks(repeater);
                        if (dragging) {
                            snapToEdge();
                        } else if (!repeatFired) {
                            fire(keyCode);   // 普通点按：一次按键
                        }
                        return true;
                    }
                }
                return false;
            }
        });
    }

    private void fire(int keyCode) {
        KeyInjector.send(keyCode);
        buzz();
    }

    private void buzz() {
        try {
            if (vib != null && vib.hasVibrator()) {
                vib.vibrate(VibrationEffect.createOneShot(6, 30));
            }
        } catch (Throwable ignored) {
        }
    }

    private void snapToEdge() {
        if (pill == null) return;
        int sw = getResources().getDisplayMetrics().widthPixels;
        int sh = getResources().getDisplayMetrics().heightPixels;
        int w = pill.getWidth();
        int hgt = pill.getHeight();
        if (w <= 0 || hgt <= 0) return;
        float d = getResources().getDisplayMetrics().density;
        int margin = (int) (4 * d);
        lp.x = (lp.x + w / 2) < sw / 2 ? margin : sw - w - margin;
        if (lp.y < 0) lp.y = 0;
        if (lp.y + hgt > sh) lp.y = sh - hgt;
        safeUpdate();
    }

    private void safeUpdate() {
        try {
            wm.updateViewLayout(pill, lp);
        } catch (Throwable ignored) {
        }
    }

    // ---------------- 通知 ----------------

    private Notification buildNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            NotificationChannel ch = new NotificationChannel(CH_ID, "悬浮条运行中",
                    NotificationManager.IMPORTANCE_MIN);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
        PendingIntent pi = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        return new Notification.Builder(this, CH_ID)
                .setContentTitle("音量悬浮条")
                .setContentText("点 ＋ / － 等于按实体音量键")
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
            if (pill != null) wm.removeView(pill);
        } catch (Throwable ignored) {
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}