# Caihong Pen Lab 0.26-oppo3

Experimental fork of v0.26 (c61b808). No hardware validation. The remaining upstream README describes the original release. Do not use its update links for this build.

## 从 Caihong Pen Lab 0.26-oppo1 或 0.26-oppo2 升级

在 KernelSU 中直接选择新版模块 ZIP 并重启、解锁。不要卸载旧测试版或单独替换 APK。模块 ID 和包名不变，正式测试包沿用原测试签名。启动脚本使用 install -r 更新并核对安装后 APK 的 SHA-256，只有一致才会启动新版输入桥。若系统要求确认安装，请核对应用名称并允许更新。自行构建的不同签名包不能直接覆盖。

1. 打开 Caihong Pen Lab，确认系统显示应用版本 0.26-oppo3。先看只读状态，确认基础书写正常。新版模块和应用的 versionCode 均为 28。
2. 点“OPPO · 开启本次连接增强”，保持连接最多等 6 秒。只需反馈应用顶部提示，无需发日志。
3. “增强已开启”出现后再点一次 Test vibration，等 4 秒并留意手感。ATT 写入成功只能确认蓝牙层写入。4 秒内出现 2c 92 01 同前缀通知只作为旁证，协议未确认该指令有必回的成功码。没有通知也不能判定震动失败。若仍只读，内核计数表示通过完整核验的节点数量。ID、父设备、来源、事件或 helper 超时提示各自标明检查未通过的阶段。若 Android 只看到一个设备但内核各有一个，同样可以通过。
4. 断开蓝牙后重新连接应回到只读。重新连接、节点变化或长时间收不到新结果都需要再明确开启。若要降级，Android 可能拒绝较低版本号，请先备份设置，按下方步骤卸载测试版并重启，再刷回旧 ZIP，勿强制降级。

## 从海外原版首次安装与回退

1. 先确认蓝牙已配对、Notein 能书写。仅保留一支受支持的笔。记录原设置并保留原版 ZIP。原版卸载会清除应用数据。先用 KernelSU 卸载 pad2_stylo2，重启并确认原应用已卸载。不要两套并用或绕过签名检查。
2. 在 caihong 上用 KernelSU 选择 CaihongPen-v0.26-oppo3.zip，重启并解锁。模块会安装独立签名的 io.github.zhhfff.caihongpen、加入 Doze 白名单、运行上游输入桥及 Saber 工具监视器。不要单独覆盖安装 APK。本版不自动授权无障碍、使用情况访问、悬浮窗或安全设置写入。依赖这些权限的应用切换与快捷操作可能不可用。
3. 打开 Caihong Pen Lab，先不要点增强。确认 OPPO 只读提示、Notein 书写、有线键盘及触控板。MT Root 终端仅复制以下过滤结果，勿分享完整调试日志或配对信息。

    logcat -d -s Stylo2:I | grep 'service=.* characteristic=.* properties='

4. 如显示不兼容或未识别，停止增强测试。布局匹配仅说明 UUID 和属性符合要求，无法证明指令语义一致。愿意尝试时才点 OPPO · 开启本次连接增强。此时核对内核中的两个真实 HID 节点，缺任一个会保持只读。订阅四个通知并读取电量成功后会发送当前书写反馈和演示设置。先试一次振动，再试双击，最后测试演示。蓝牙断开即取消本次授权。异常时关闭演示、断开蓝牙，重新连接后只读复查。
5. 回退时用 KernelSU 卸载 caihong_pen_lab 并重启，确认独立应用消失，必要时手动卸载独立应用。再按需装回原版 ZIP。不同签名的测试版也需先卸载。没有 ROM、固件或内核改动。

## oppo3 的边界修正

本次修正来自代码和模拟输入复审，没有 oppo2 的真机结果。OPPO 的电量读取必须返回一个 0–100 的字节。即使 ATT 成功，空值、异常长度或越界数值也会中止，保持未发增强指令。四次订阅依次为命令、双击、电量和磁吸状态。失败提示中的序号指明停在哪次订阅。服务结束后旧读取循环不再继续消费新服务的数据，阻塞中的读取在返回时也会检查停服状态。未新增命令或权限。

## 内核核验原理

Android InputReader 可以将硬件标识、位置等相同且类别兼容的子设备合并。应用层计数仅用作诊断，无法据此证明合并或权限问题。参考 [InputReader.cpp](https://github.com/LineageOS/android_frameworks_native/blob/lineage-24.0/services/inputflinger/reader/InputReader.cpp)。

Root helper 每两秒只读检查 /proc/bus/input/devices。要求 Mouse 和 Keyboard 分别精确匹配 OPPO Pencil 2 Pro 全名、0005/22d9/386a/0101、相同蓝牙 HID 父设备、不同 input 与 event 节点。没有对应父设备的 uinput 虚拟节点不通过。通过现有应用私有 FIFO 单向传递有限状态、启动后单调时间、计数和临时 input 编号。不传原始地址、序列号、系统路径或日志。没有新增命令入口，不接收路径参数。只接受点击后采样、属于当前 GATT 会话且不超过 3 秒的结果。增强期间持续检查，超过 5.5 秒失效。该核验不能在硬件层证明蓝牙外设真实性。

## Scope and verification

Only the exact OPPO Pencil 2 Pro Bluetooth name enters OPPO discovery. The original OnePlus Stylo 2 prefix remains supported. Multiple recognized bonds block initial selection. HID nodes are checked separately via sysfs. GATT and HID identities are indirect evidence, not cryptographic device authentication. No identifier is collected to correlate them. Only service and characteristic UUIDs and properties are logged by discovery. No raw incoming payloads are logged. Unrelated upstream debug UI may include app or shortcut details.

Both profiles require unique command and status services, four notification characteristics with one CCCD each, acknowledged command writes and readable battery. The allowlist covers only upstream 91/92/93/94 frames, excluding firmware and UART. Subscription or read failure stops the session before commands. A failed operation closes the client. Toggle Bluetooth to start again. No automatic updater.

Use JDK 21, Android platform 35 and build tools 36.0.0. Set JAVA_HOME, ANDROID_HOME, KEYSTORE (new external path) and KS_PASS (private) first. Keep the key outside the checkout.

    ./gradlew --version
    bash tests/run.sh
    bash tools/build.sh
    bash tests/verify.sh

Host tests cover policy and input matching. Packaging checks verify the ZIP, embedded helper, APK identity and signature. They cannot exercise Android BLE callbacks, permissions, KernelSU boot or physical behavior.
