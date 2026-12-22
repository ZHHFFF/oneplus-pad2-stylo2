# Caihong Pen Lab 0.26-oppo1

Experimental fork of v0.26 (c61b808). No hardware validation. The remaining upstream README describes the original release. Do not use its update links for this build.

## 安装与回退

1. 先确认蓝牙已配对、Notein 能书写。仅保留一支受支持的笔。记录原设置并保留原版 ZIP。原版卸载会清除应用数据。先用 KernelSU 卸载 pad2_stylo2，重启并确认原应用已卸载。不要两套并用或绕过签名检查。
2. 在 caihong 上用 KernelSU 选择 CaihongPen-v0.26-oppo1.zip，重启并解锁。模块会安装独立签名的 io.github.zhhfff.caihongpen、加入 Doze 白名单、运行上游输入桥及 Saber 工具监视器。不要单独覆盖安装 APK。本版不自动授权无障碍、使用情况访问、悬浮窗或安全设置写入。依赖这些权限的应用切换与快捷操作可能不可用。
3. 打开 Caihong Pen Lab，先不要点增强。确认 OPPO 只读提示、Notein 书写、有线键盘及触控板。MT Root 终端仅复制以下过滤结果，勿分享完整调试日志或配对信息。

    logcat -d -s Stylo2:I | grep 'service=.* characteristic=.* properties='

4. 如显示不兼容或未识别，停止增强测试。布局匹配仅说明 UUID 和属性符合要求，无法证明指令语义一致。愿意尝试时才点 OPPO · Enable for this connection。此时再次核对 Android 可见的两个 HID 名称和 VID/PID，缺任一个会保持只读。订阅四个通知并读取电量成功后会发送当前书写反馈和演示设置。先试一次振动，再试双击，最后测试演示。蓝牙断开即取消本次授权。异常时关闭演示、断开蓝牙，重新连接后只读复查。
5. 回退时用 KernelSU 卸载 caihong_pen_lab 并重启，确认独立应用消失，必要时手动卸载独立应用。再按需装回原版 ZIP。不同签名的测试版也需先卸载。没有 ROM、固件或内核改动。

## Scope and verification

Only the exact OPPO Pencil 2 Pro Bluetooth name enters OPPO discovery. The original OnePlus Stylo 2 prefix remains supported. Multiple recognized bonds block initial selection. HID nodes are checked separately via sysfs. GATT and HID identities are indirect evidence, not cryptographic device authentication. No identifier is collected to correlate them. Only service and characteristic UUIDs and properties are logged by discovery. No raw incoming payloads are logged. Unrelated upstream debug UI may include app or shortcut details.

Both profiles require unique command and status services, four notification characteristics with one CCCD each, acknowledged command writes and readable battery. The allowlist covers only upstream 91/92/93/94 frames, excluding firmware and UART. Subscription or read failure stops the session before commands. A failed operation closes the client. Toggle Bluetooth to start again. No automatic updater.

Use JDK 21, Android platform 35 and build tools 36.0.0. Set JAVA_HOME, ANDROID_HOME, KEYSTORE (new external path) and KS_PASS (private) first. Keep the key outside the checkout.

    ./gradlew --version
    bash tests/run.sh
    bash tools/build.sh
    bash tests/verify.sh

Host tests cover policy and input matching. Packaging checks verify the ZIP, embedded helper, APK identity and signature. They cannot exercise Android BLE callbacks, permissions, KernelSU boot or physical behavior.
