# 🔊 音量悬浮条 (VolumeFloat)

> 用屏幕上的悬浮条，代替坏掉的实体音量键。需要 root。

## 它做了什么

点悬浮条上的 **＋ / －**，App 通过 root 注入一次真实的 `KEYCODE_VOLUME_UP` / `KEYCODE_VOLUME_DOWN`。

这两个 keycode 走的是系统输入链路（InputDispatcher → PhoneWindowManager → AudioService），
和你用手按下实体音量键 **完全同一条路**。所以：

- 系统原生的音量面板由系统自己弹出来，App 不画任何音量条
- 当前激活的音频流（媒体 / 铃声 / 通话 / 闹钟）自动跟随系统逻辑
- 静音、振动、长按快调、音量键截屏、音量键唤醒小爱……系统原有的行为全部照旧生效

一句话：它不是"另一个调节音量的 App"，它就是实体音量键。

## 用法

1. 安装后打开 App，授予「悬浮窗」权限，root 授权弹窗点允许
2. 悬浮条自动出现在屏幕右边
3. 单击 ＝ 调一格；按住 ＝ 连续调节；拖动 ＝ 换位置（松手自动吸附到左右边）
4. 常驻通知里可以看到运行状态，App 界面里可随时关闭

## 要求

- Android 8.0+（minSdk 26）
- **root**（通过 `su` 执行 `input keyevent`）

## 构建

GitHub Actions 自动构建：推送 `v*` 标签即触发，产出 APK 并自动创建 Release。

```bash
git tag v1.0.0 && git push origin v1.0.0
```

## 主要文件

| 文件 | 作用 |
|---|---|
| `KeyInjector.java` | 常驻 su shell，写入 `input keyevent` 指令（避免每次点击都 fork 进程） |
| `FloatingService.java` | 前台服务 + 悬浮胶囊（＋/－ 两格，支持长按连发、拖动吸附） |
| `MainActivity.java` | 入口页：权限检查、开关 |

## 更新日志

### v1.0.0
- 首个版本：悬浮条注入真实音量键，长按连发，拖动吸附边缘

## 作者

QQ：**3519425997**
