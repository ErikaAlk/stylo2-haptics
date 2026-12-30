# Stylo2 Haptics

[更新记录](CHANGELOG.md)

2.1.1 支持在兼容的 ColorOS 平板上使用手写笔模拟书写震感。辅助应用需要系统手写笔服务和系统已授予的 `com.oplus.permission.safe.IOT`。安装包使用原应用包名 `io.github.yeetingwaterbottle.stylo2.haptics`。

## 使用

将手写笔与平板配对，打开系统书写震感。在应用中检查“手写笔服务”状态。

- 打开“自动模式”，在“前台检测”中启用本应用的无障碍服务，再选择“允许震感的应用”。前台检测使用窗口切换事件，服务配置禁止读取界面内容。
- 使用[墨鹅笔记](https://github.com/ErikaAlk/NoteGoose-Android)时，打开“墨鹅笔记”开关。在笔记应用中选择笔刷即可预设笔型。再次点击选中的笔刷，可以在“书写震感”中为它选择手感。笔尖按下时开始振动，抬笔和取消时停止。切换到其他允许的应用后，恢复“其他应用的震感”预设。
- 关闭自动模式后可以选择铅笔、橡皮、圆珠笔或钢笔，并使用“手动开启震感”开关。

覆盖更新需使用与原安装包相同的证书，原来的应用名单、预设和自动模式设置会保留。卸载会清除这些设置。普通安装不会自动取得系统手写笔权限。

## 笔记应用接口

两款应用使用同一签名证书。服务仅接收 `click.erikaalk.notegoose` 的调用，同时检查签名权限、自动模式、应用名单和前台窗口。选笔时检查手写笔连接、反馈能力和系统开关，系统通知设备或开关变化时清除原有结果。专用荧光笔震感需要系统支持相应笔型。震感强度沿用平板的设置。

`IPenFeedback.aidl` 由两个工程共同维护。`status` 只查询能力，`prepare` 预设笔型，`contact` 接收按下与抬起事件。结束书写时恢复其他应用的预设。系统接口来自 [OPPO 手写笔 SDK](https://repo.maven.apache.org/maven2/com/oplus/ocs/ipe_sdk/1.0.4/)，接入条件见[开放平台说明](https://open.oppomobile.com/documentation/page/info?id=13306)。

## 构建

准备 JDK 21、Android SDK 37.0 和可用的 ColorOS UIKit 工程。默认在同级目录查找 `coloros-ui-kit/android`，其他目录可通过 `-PcolorosKit` 指定。使用 Gradle Wrapper 在项目根目录构建。

```powershell
.\gradlew.bat :app:assembleDebug
```

APK 位于 `app/build/outputs/apk/debug/app-debug.apk`。模拟器可检查界面、连接状态和应用名单。笔身实际震感需要在平板和已配对的手写笔上验证。
