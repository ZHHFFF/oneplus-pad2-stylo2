package io.github.ardyln.stylo2

import io.github.ardyln.stylo2.PenPolicy.Attribute

fun main() = with(PenProtocol) {
    check(PenPolicy.supported("OnePlus Stylo 2"))
    check(PenPolicy.supported("OnePlus Stylo 2 ABC"))
    check(PenPolicy.supported("OPPO Pencil 2 Pro"))
    for (bad in listOf(null, "OPPO Pencil 2 Pro Keyboard", "OPPO Pad 3 Pro Keyboard",
        "OPPO Pencil 2 Pro X", "Stylo 2 keys", "pogo_touchpad")) check(!PenPolicy.supported(bad))
    val good = listOf(Attribute(COM_SERVICE, COM_WRITE, 28, 1),
        Attribute(COM_SERVICE, BATTERY_READ, 2, 0)) +
        listOf(BUTTON, BATTERY, MAGNET).map { Attribute(STATUS_SERVICE, it, 16, 1) }
    check(PenPolicy.compatible(good))
    check(!PenPolicy.compatible(emptyList()))
    for (a in good) {
        check(!PenPolicy.compatible(good - a))
        check(!PenPolicy.compatible(good + a))
        check(!PenPolicy.compatible(good - a + a.copy(service = CCC)))
        check(!PenPolicy.compatible(good - a + a.copy(properties = 0)))
        if (a.cccCount == 1) check(!PenPolicy.compatible(good - a + a.copy(cccCount = 0)))
    }
    check(!PenPolicy.compatible(good.drop(1) + good.first().copy(properties = 20)))
    for (cmd in listOf(presentation(false), presentation(true), presentationMode(1),
        texture(true, 3, 4), texture(false, 0, 0), buzz())) {
        check(PenPolicy.safe(cmd))
        check(!PenPolicy.safe(cmd + 0.toByte()))
        check(!PenPolicy.safe(cmd.clone().apply { this[1] = 0 }))
    }
    for (level in 0..100) {
        check(batteryDecision(true, byteArrayOf(level.toByte())) == BatteryDecision.USE)
    }
    val badLevels = listOf(null, byteArrayOf(), byteArrayOf(101), byteArrayOf(-1), byteArrayOf(1, 2))
    for (value in badLevels) {
        check(batteryDecision(true, value) == BatteryDecision.STOP)
        check(batteryDecision(false, value) == BatteryDecision.SKIP)
    }

    val test = BuzzObservation()
    val prefix = byteArrayOf(0x2c, 0x92.toByte(), 1)
    check(!test.written() && !test.observe(100, prefix))
    test.start(100)
    check(!test.observe(99, prefix))
    check(!test.observe(100, byteArrayOf(0x2c)))
    check(!test.observe(100, presentation(true)))
    check(!test.observe(100, prefix.clone().apply { this[2] = 2 }))
    check(test.observe(100, prefix + byteArrayOf(127, 3)))
    check(!test.observe(101, prefix))
    check(test.label().contains("等待 ATT") && test.label().contains("观察到"))
    check(test.written() && !test.written() && test.label().contains("ATT 写入成功"))
    test.start(200)
    check(test.written() && test.label().contains("暂未见"))
    check(!test.observe(4201, prefix))
    test.start(500)
    check(test.written() && test.observe(4500, prefix))
    test.clear()
    check(test.label().isEmpty() && !test.observe(4600, prefix))
    println("Battery range and malformed reads, ATT and bounded reply-prefix observations OK")

    var stopped = false
    val received = mutableListOf<String>()
    val lines = "bad\nHID2 one\nHID2 two\nHID2 three\n".reader().buffered()
    readHelperLines(lines, { stopped }) { k, v -> received.add("$k $v"); stopped = true }
    check(received == listOf("HID2 one") && lines.readLine() == "HID2 two")
    var checks = 0
    readHelperLines("HID2 stale".reader().buffered(), { ++checks > 1 }) { _, _ -> error("late callback") }
    check(checks == 2)
    println("Helper stops between lines and discards in-flight reads after stop OK")

    val gate = HidLease()
    val g = Any()
    val other = Any()
    val match = "1100:OK:1:1:21:22"
    check(gate.sample(g, 1200, match) == HidLease.Result.IGNORE)
    gate.begin(g, 1000)
    check(gate.sample(g, 1200, "999:OK:1:1:21:22") == HidLease.Result.IGNORE)
    check(gate.sample(other, 1200, match) == HidLease.Result.IGNORE)
    check(gate.sample(g, 1200, "1300:OK:1:1:21:22") == HidLease.Result.IGNORE)
    // Android can expose one logical device. Only the fresh pair reported by the kernel counts.
    check(gate.sample(g, 1200, match) == HidLease.Result.ACCEPT)
    check(gate.valid(g, 1200) && !gate.valid(other, 1200))
    check(gate.sample(g, 1300, match) == HidLease.Result.IGNORE)
    check(gate.sample(g, 3101, "3100:OK:1:1:21:22") == HidLease.Result.RENEW)
    check(gate.sample(g, 5101, "5100:OK:1:1:21:23") == HidLease.Result.BLOCK)
    gate.clear()
    check(!gate.valid(g, 5101))
    gate.begin(other, 8000)
    check(gate.sample(other, 8100, match) == HidLease.Result.IGNORE)
    check(gate.sample(other, 8300, "8200:COUNT:0:1") == HidLease.Result.BLOCK)
    gate.begin(g, 10000)
    check(gate.sample(g, 10101, "10100:OK:1:1:1:2") == HidLease.Result.ACCEPT)
    check(!gate.valid(g, 15601))
    check(gate.sample(g, 16000, "15999:OK:1:1:1:2") == HidLease.Result.BLOCK)
    println("HID session freshness, replay, disconnect, expiry and replacement OK")
    println("GATT policy OK")
}
