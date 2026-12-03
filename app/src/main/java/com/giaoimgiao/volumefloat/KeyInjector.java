package com.giaoimgiao.volumefloat;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;

/**
 * root 注入真实音量键（串行 + 同步确认）。
 *
 * 关键点：`input keyevent` 每次都要 fork 一个 app_process，耗时 100~250ms。
 * 如果按固定间隔往 su 的 stdin 里猛写，命令会在 shell 里排队，
 * 手指松开后仍在"补执行"，表现就是音量一直涨、停不下来。
 *
 * 所以这里改为【在途只有一条】：
 *   写完一条指令，立刻等 shell 回一个完成标记（echo），拿到标记才返回。
 *   调用方在专用工作线程里执行，因此永远不会堆积，松手即停。
 *
 * 走的是 KEYCODE_VOLUME_UP(24) / KEYCODE_VOLUME_DOWN(25)，
 * 与实体音量键完全同链路，音量面板与音频流全由系统自己处理。
 */
final class KeyInjector {

    static final int VOLUME_UP = 24;
    static final int VOLUME_DOWN = 25;

    /** 完成标记；用不太可能与 su 输出撞车的前后缀 */
    private static final String MARK = "__VF_DONE_";

    private static Process proc;
    private static OutputStream stdin;
    private static BufferedReader stdout;
    private static int seq;

    private KeyInjector() {
    }

    /**
     * 注入一次按键，阻塞到本次执行完成（约 100~250ms）。
     * 必须在非主线程调用。失败静默返回，不抛异常。
     */
    static synchronized void send(int keyCode) {
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                ensureShell();
                seq++;
                String mark = MARK + seq + "__";
                // 先把 keyevent 跑完，再回标；&& 保证顺序
                String line = "input keyevent " + keyCode + ";echo " + mark + "\n";
                stdin.write(line.getBytes());
                stdin.flush();
                if (awaitMark(mark)) return;
            } catch (Throwable t) {
                closeQuietly();
            }
        }
    }

    private static void ensureShell() throws Exception {
        if (proc != null && proc.isAlive() && stdin != null && stdout != null) return;
        closeQuietly();
        proc = new ProcessBuilder("su").redirectErrorStream(true).start();
        stdin = proc.getOutputStream();
        stdout = new BufferedReader(new InputStreamReader(proc.getInputStream()));
    }

    /** 读到自己的完成标记就返回 true；超过时限返回 false 触发重建 */
    private static boolean awaitMark(String mark) {
        long deadline = System.currentTimeMillis() + 1500;
        try {
            String s;
            while (System.currentTimeMillis() < deadline) {
                s = stdout.readLine();
                if (s == null) return false;          // shell 挂了
                if (s.contains(mark)) return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static void closeQuietly() {
        try { if (stdin != null) stdin.close(); } catch (Throwable ignored) { }
        try { if (stdout != null) stdout.close(); } catch (Throwable ignored) { }
        try { if (proc != null) proc.destroy(); } catch (Throwable ignored) { }
        stdin = null;
        stdout = null;
        proc = null;
    }
}