package com.giaoimgiao.volumefloat;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * 入口页：开/关悬浮条。
 * 无日志、无轮询、无后台检测——只在 onResume 读一次系统状态。
 */
public class MainActivity extends Activity {

    private TextView statusView;
    private Button toggle;
    private int padDp;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        float d = getResources().getDisplayMetrics().density;
        int pad = (int) (22 * d);
        padDp = (int) (16 * d);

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
        desc.setText("点 ＋ / － 等于按一次实体音量键，系统自己的音量面板会弹出来。\n\n"
                + "· 单击：调一格\n"
                + "· 按住：连续调节\n"
                + "· 拖动：挪到任意位置\n"
                + "· 3 秒不动：自动收成屏幕边一条细线，点细线展开");
        desc.setTextSize(14);
        desc.setTextColor(0xFF7A7A85);
        desc.setLineSpacing(9 * d, 1f);
        desc.setPadding(0, (int) (12 * d), 0, (int) (22 * d));
        root.addView(desc);

        statusView = new TextView(this);
        statusView.setTextSize(14);
        statusView.setTextColor(0xFF1A1A1E);
        statusView.setPadding(padDp, padDp, padDp, padDp);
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
                    startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:" + getPackageName())));
                } else {
                    startFloat();
                }
                // 服务启停是异步的，稍后再读一次状态
                toggle.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        render();
                    }
                }, 300);
            }
        });
        root.addView(toggle);

        ScrollView sv = new ScrollView(this);
        sv.addView(root);
        setContentView(sv);
    }

    private void startFloat() {
        Intent i = new Intent(this, FloatingService.class);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
        else startService(i);
    }

    private void render() {
        boolean overlay = Settings.canDrawOverlays(this);
        boolean running = FloatingService.ALIVE;

        StringBuilder sb = new StringBuilder();
        sb.append("悬浮窗权限    ").append(overlay ? "已授予" : "未授予");
        sb.append("\n悬浮条         ").append(running ? "运行中" : "已停止");
        if (!overlay) sb.append("\n\n点「开启」会先带你去开悬浮窗权限。");
        statusView.setText(sb.toString());

        toggle.setText(running ? "关闭悬浮条" : "开启悬浮条");
        toggle.setBackgroundColor(running ? 0xFFE8E8EE : 0xFF3D7EFF);
        toggle.setTextColor(running ? 0xFF1A1A1E : Color.WHITE);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (Settings.canDrawOverlays(this) && !FloatingService.ALIVE) {
            startFloat();          // 权限一给就自动开
        }
        render();
    }
}