package com.giaoimgiao.volumefloat;

import java.io.OutputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 用 root 权限注入真实音量键。
 *
 * 注入的是 KEYCODE_VOLUME_UP(24) / KEYCODE_VOLUME_DOWN(25)，
 * 走 InputDispatcher → PhoneWindowManager → AudioService，
 * 与按实体音量键 100% 同链路，所以系统原生音量条、当前音频流、
 * 静音/振动切换、长按截屏等等全部由系统自己处理，本模块不介入。
 *
 * 常驻一个 su shell，按键指令写到它的 stdin，
 * 避免每次点击都 fork 新进程（fork 一次约 100ms，手感会发黏）。
 */
final class KeyInjector {

    static final int VOLUME_UP = 24;
    static final int VOLUME_DOWN = 25;

    private static Process proc;
    private static OutputStream stdin;

    /** 单线程串行发送，保证连按顺序不乱，也不阻塞主线程 */
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();

    private static Boolean rootCache;

    private KeyInjector() {
    }

    /** 缓存读；null 表示还在后台检测中（UI 显示“检测中…”），绝不阻塞主线程 */
    static Boolean cachedRoot() {
        if (rootCache == null) {
            synchronized (KeyInjector.class) {
                if (!PROBING) {
                    PROBING = true;
                    IO.execute(new Runnable() {
                        @Override
                        public void run() {
                            hasRoot();
                        }
                    });
                }
            }
        }
        return rootCache;
    }

    private static boolean PROBING = false;

    /** 只真正 fork 一次，之后读缓存 */
    static boolean hasRoot() {
        if (rootCache != null) return rootCache;
        Process p = null;
        try {
            p = new ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start();
            byte[] buf = new byte[160];
            int n = p.getInputStream().read(buf);
            String out = n > 0 ? new String(buf, 0, n) : "";
            p.waitFor();
            rootCache = out.contains("uid=0");
        } catch (Throwable t) {
            rootCache = Boolean.FALSE;
        } finally {
            if (p != null) try { p.destroy(); } catch (Throwable ignored) { }
        }
        return rootCache;
    }

    static void send(final int keyCode) {
        IO.execute(new Runnable() {
            @Override
            public void run() {
                rawSend(keyCode);
            }
        });
    }

    private static synchronized void rawSend(int keyCode) {
        byte[] cmd = ("input keyevent " + keyCode + "\n").getBytes();
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                if (proc == null || !proc.isAlive() || stdin == null) {
                    proc = new ProcessBuilder("su").redirectErrorStream(true).start();
                    drain(proc);                       // 不读掉输出，缓冲满会阻塞
                    stdin = proc.getOutputStream();
                }
                stdin.write(cmd);
                stdin.flush();
                return;
            } catch (Throwable t) {
                closeQuietly();
            }
        }
    }

    private static void drain(final Process p) {
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    byte[] b = new byte[256];
                    while (p.getInputStream().read(b) != -1) { /* discard */ }
                } catch (Throwable ignored) {
                }
            }
        });
        t.setDaemon(true);
        t.start();
    }

    private static void closeQuietly() {
        try { if (stdin != null) stdin.close(); } catch (Throwable ignored) { }
        try { if (proc != null) proc.destroy(); } catch (Throwable ignored) { }
        stdin = null;
        proc = null;
    }
}