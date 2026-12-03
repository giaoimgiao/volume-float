package com.giaoimgiao.volumefloat;

import java.io.OutputStream;

/**
 * root 注入真实音量键。
 *
 * KEYCODE_VOLUME_UP(24) / KEYCODE_VOLUME_DOWN(25) 走 InputDispatcher →
 * PhoneWindowManager → AudioService，与实体音量键完全同链路，
 * 系统原生音量条、音频流选择、静音/振动等行为全部由系统自己处理。
 *
 * 常驻一个 su shell，指令写进它的 stdin，避免每次点击都 fork 进程。
 * 全静态、零日志、无轮询。
 */
final class KeyInjector {

    static final int VOLUME_UP = 24;
    static final int VOLUME_DOWN = 25;

    private static Process proc;
    private static OutputStream stdin;

    private KeyInjector() {
    }

    /**
     * 发送一次按键。调用方已在工作线程，这里只做写管道（微秒级）。
     * 失败时重建一次 shell 重试，不会抛异常给调用方。
     */
    static synchronized void send(int keyCode) {
        byte[] cmd = ("input keyevent " + keyCode + "\n").getBytes();
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                if (proc == null || !proc.isAlive() || stdin == null) {
                    proc = new ProcessBuilder("su").redirectErrorStream(true).start();
                    drain(proc);                 // 不读掉输出，缓冲满会阻塞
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

    /** su 的输出必须有人消费，否则管道缓冲写满后 input 会被阻塞 */
    private static void drain(final Process p) {
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    byte[] b = new byte[128];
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