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
    println("GATT policy OK")
}
