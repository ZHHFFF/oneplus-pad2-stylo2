package io.github.ardyln.stylo2

import java.util.UUID

internal object PenPolicy {
    const val OPPO = "OPPO Pencil 2 Pro"
    fun supported(name: String?) = name == OPPO || name?.startsWith(PenProtocol.NAME_PREFIX) == true

    data class Attribute(val service: UUID, val uuid: UUID, val properties: Int, val cccCount: Int)

    // Android properties READ=2, WRITE (acknowledged)=8, NOTIFY=16.
    fun compatible(attrs: List<Attribute>): Boolean = with(PenProtocol) {
        fun has(service: UUID, uuid: UUID, flags: Int): Boolean {
            val a = attrs.singleOrNull { it.service == service && it.uuid == uuid } ?: return false
            return a.properties and flags == flags && (flags and 16 == 0 || a.cccCount == 1)
        }
        has(COM_SERVICE, COM_WRITE, 24) && has(COM_SERVICE, BATTERY_READ, 2) &&
            listOf(BUTTON, BATTERY, MAGNET).all { has(STATUS_SERVICE, it, 16) }
    }

    fun safe(bytes: ByteArray): Boolean = with(PenProtocol) {
        when (bytes.getOrNull(1)?.toInt()?.and(255)) {
            0x91 -> bytes.contentEquals(presentation(true)) || bytes.contentEquals(presentation(false))
            0x92 -> bytes.contentEquals(buzz())
            0x93 -> (0..1).any { bytes.contentEquals(presentationMode(it)) }
            0x94 -> bytes.size == 5 && bytes[0].toInt() == 44 && bytes[2].toInt() == 2 &&
                bytes[3].toInt() in 0..3 && bytes[4].toInt() in 0..5
            else -> false
        }
    }
}
