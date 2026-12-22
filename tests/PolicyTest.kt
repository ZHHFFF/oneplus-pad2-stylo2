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
