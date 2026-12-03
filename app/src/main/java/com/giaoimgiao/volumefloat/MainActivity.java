package com.giaoimgiao.volumefloat;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * 入口页只做一件事：把悬浮条开起来。
 * 页面本身不画音量条——音量面板永远是系统原生的。
 */
public class MainActivity extends Activity {

    private TextView statusView;
    private Button toggle;
    private final Handler h = new Handler(Looper.getMainLooper());

    private final Runnable refresh = new Runnable() {
        @Override
        public void run() {
            render();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        float d = getResources().getDisplayMetrics().density;
        int pad = (int) (22 * d);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, (int) (46 * d), pad, pad);
        root.setBackgroundColor(0xFFF4F5F8);

        TextView title = new TextView(this);
        title.setText("音量悬浮条");
        title.setTextSize(25);
        title.setTextColor(0xFF1A1A1E);
        root.addView(title);

        TextView desc = new TextView(this);
        desc.setText("实体音量键的替身。点 ＋ / － 就是按一次音量键，"
                + "系统自己的音量面板会弹出来，媒体、铃声、通话都跟系统走。\n\n"
                + "· 单击：调一格\n· 按住：连续调节\n· 拖动：把悬浮条挪到任意位置");
        desc.setTextSize(14);
        desc.setTextColor(0xFF7A7A85);
        desc.setLineSpacing(9 * d, 1f);
        desc.setPadding(0, (int) (12 * d), 0, (int) (22 * d));
        root.addView(desc);

        statusView = new TextView(this);
        statusView.setTextSize(14);
        statusView.setTextColor(0xFF1A1A1E);
        statusView.setPadding((int) (16 * d), (int) (16 * d), (int) (16 * d), (int) (16 * d));
        statusView.setLineSpacing(9 * d, 1f);
        GradientDrawable card = new GradientDrawable();
        card.setCornerRadius(12 * d);
        card.setColor(Color.WHITE);
        statusView.setBackground(card);
        root.addView(statusView);

        toggle = new Button(this);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, (int) (52 * d));
        blp.topMargin = (int) (18 * d);
        toggle.setLayoutParams(blp);
        toggle.setTextSize(16);
        toggle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (FloatingService.ALIVE) {
                    stopService(new Intent(MainActivity.this, FloatingService.class));
                } else if (!Settings.canDrawOverlays(MainActivity.this)) {
                    requestOverlay();
                    return;
                } else {
                    startFloat();
                }
                h.postDelayed(refresh, 250);
            }
        });
        root.addView(toggle);

        ScrollView sv = new ScrollView(this);
        sv.addView(root);
        setContentView(sv);

        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
    }

    private void startFloat() {
        Intent i = new Intent(this, FloatingService.class);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
        else startService(i);
    }

    private void requestOverlay() {
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
        } catch (Throwable ignored) {
        }
    }

    private void render() {
        boolean overlay = Settings.canDrawOverlays(this);
        Boolean root = KeyInjector.cachedRoot();
        boolean running = FloatingService.ALIVE;

        StringBuilder sb = new StringBuilder();
        sb.append("悬浮窗权限    ").append(overlay ? "已授予" : "未授予");
        sb.append("\nroot 权限      ")
          .append(root == null ? "检测中…" : (root ? "可用" : "不可用"));
        sb.append("\n悬浮条         ").append(running ? "运行中" : "已停止");
        if (!overlay) sb.append("\n\n点「开启」会先带你去开悬浮窗权限。");
        else if (Boolean.FALSE.equals(root)) {
            sb.append("\n\n未检测到 root：音量键注入依赖 su，请确认已授权本应用。");
        }
        statusView.setText(sb.toString());

        toggle.setText(running ? "关闭悬浮条" : "开启悬浮条");
        toggle.setBackgroundColor(running ? 0xFFE8E8EE : 0xFF3D7EFF);
        toggle.setTextColor(running ? 0xFF1A1A1E : Color.WHITE);
    }

    @Override
    protected void onResume() {
        super.onResume();
        boolean overlay = Settings.canDrawOverlays(this);
        if (overlay && !FloatingService.ALIVE) {
            startFloat();      // 权限一给就自动开，用户只需点一次
        }
        h.postDelayed(refresh, 150);
    }

    @Override
    protected void onDestroy() {
        h.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}