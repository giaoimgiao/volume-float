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

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 刘海式音量条：屏幕顶部正中、状态栏下沿。
 *
 * 收起态：一条小横条把手，几乎不可见。
 * 展开态：横排「－」「＋」胶囊；点一下注入一次真实音量键，
 *         系统原生音量面板与音频流全由系统自己处理。
 *
 * ===== 长按为什么不跑飞（关键设计）=====
 * `input keyevent` 每条都要 fork app_process，耗时 100~250ms。
 * 若按固定间隔猛写 su stdin，命令会在 shell 里排队，松手后继续补执行
 * —— 这就是"松手了音量还在涨"的根因。三处保障：
 *
 * 1) 在途只有一条：KeyInjector.send 写完指令必须读到 shell 回的完成标记才返回，
 *    因此注入速率天然被限制在 ~4-8 次/秒，绝不会堆积。
 * 2) 代际隔离：每次按下 new 一个 Press 对象，注入任务只认自己那个 Press。
 *    手指抬起（或换手指再按）立刻把旧 Press.alive 置 false，
 *    旧任务下一轮检查就退出，不会被新的按下"复活"。
 * 3) 多重刹车：UP / CANCEL / OUTSIDE / 手指滑出 DROP_RADIUS /
 *    单次按住超过 MAX_HOLD_MS / 累计次数达到 MAX_STEPS，任一命中立即停。
 *
 * 零日志、零轮询。
 */
public class FloatingService extends Service {

    static volatile boolean ALIVE = false;

    private static final String CH_ID = "vf";
    private static final int NOTIF_ID = 1001;

    private static final long IDLE_COLLAPSE_MS = 3000L;
    private static final int LONG_PRESS_DELAY = 350;   // 按住超过这么久才算长按
    private static final int REPEAT_GAP = 30;          // 相邻两次注入的最小间隔
    private static final int DROP_RADIUS_DP = 70;      // 手指跑出这么远就放弃
    private static final long MAX_HOLD_MS = 6000L;     // 单次按住硬上限
    private static final int MAX_STEPS = 24;           // 单次按住最多注入次数

    private WindowManager wm;
    private WindowManager.LayoutParams lp;
    private LinearLayout panel;
    private View bar;
    private LinearLayout barHolder;
    private LinearLayout root;
    private final Handler h = new Handler(Looper.getMainLooper());

    /** 注入专用单线程：所有 keyevent 串行执行，天然不并发 */
    private final ExecutorService injector = Executors.newSingleThreadExecutor();

    private boolean collapsed;
    private float density;
    private int statusBarH;

    /** 当前生效的按下状态；换按下就换对象 */
    private volatile Press current;

    /** 一次「按下」的生命周期。alive=false 后其注入任务立即收手，不可复活。 */
    private static final class Press {
        final int keyCode;
        final long begin = System.currentTimeMillis();
        final AtomicInteger steps = new AtomicInteger(0);
        volatile boolean alive = true;

        Press(int keyCode) {
            this.keyCode = keyCode;
        }
    }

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

        bar = new View(this);
        GradientDrawable line = new GradientDrawable();
        line.setShape(GradientDrawable.RECTANGLE);
        line.setCornerRadius(dp(3));
        line.setColor(0x4DFFFFFF);
        bar.setBackground(line);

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
        lp.y = statusBarH;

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

    // ---------------- 触摸 → 注入 ----------------

    private void bindKey(final TextView key, final int keyCode) {
        key.setOnTouchListener(new View.OnTouchListener() {
            private float downX, downY;
            private Press press;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN: {
                        downX = e.getRawX();
                        downY = e.getRawY();
                        key.setAlpha(0.5f);
                        h.removeCallbacks(autoCollapse);      // 操作中不收起
                        press = new Press(keyCode);
                        current = press;                     // 立刻成为唯一有效按下
                        dispatch(press);
                        return true;
                    }

                    case MotionEvent.ACTION_MOVE:
                        if (press != null && press.alive
                                && (Math.abs(e.getRawX() - downX) > dp(DROP_RADIUS_DP)
                                || Math.abs(e.getRawY() - downY) > dp(DROP_RADIUS_DP))) {
                            kill(press);                     // 手指跑远了：放弃
                        }
                        return true;

                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                    case MotionEvent.ACTION_OUTSIDE:
                        key.setAlpha(1f);
                        if (press != null) {
                            kill(press);        // 抬起/取消：立即刹车，不再注入下一条
                            press = null;
                        }
                        scheduleCollapse();
                        return true;
                }
                return false;
            }
        });
    }

    /** 作废一次按下：任何注入任务看到 alive=false 都会在下一条之前退出 */
    private void kill(Press p) {
        p.alive = false;
    }

    /** 交给注入线程：按下立刻注入一次（短按零延迟），仍按住才进入连发 */
    private void dispatch(final Press press) {
        injector.execute(new Runnable() {
            @Override
            public void run() {
                // 第一条不等长按窗口，按下即响应
                if (!press.alive) return;
                press.steps.incrementAndGet();
                KeyInjector.send(press.keyCode);

                // 还按着 → 等过判定窗口后开始连发
                if (!waitAlive(press, LONG_PRESS_DELAY)) return;

                while (press.alive) {
                    if (System.currentTimeMillis() - press.begin > MAX_HOLD_MS) return;
                    if (press.steps.incrementAndGet() > MAX_STEPS) return;

                    KeyInjector.send(press.keyCode);   // 串行 + 等完成标记

                    if (!waitAlive(press, REPEAT_GAP)) return;
                }
            }
        });
    }

    /** 分段睡眠，期间一发现按下被作废就立刻返回 false */
    private boolean waitAlive(Press press, long ms) {
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end) {
            if (!press.alive) return false;
            try {
                Thread.sleep(8);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return press.alive;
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
        Press p = current;
        if (p != null) p.alive = false;      // 服务死掉也要停注入
        current = null;
        h.removeCallbacksAndMessages(null);
        injector.shutdownNow();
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