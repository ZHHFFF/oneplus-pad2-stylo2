package io.github.ardyln.stylo2

import java.io.BufferedReader

/** A successful ATT read alone does not establish the value layout of the OPPO pen. */
internal enum class BatteryDecision { USE, SKIP, STOP }

internal fun batteryDecision(oppo: Boolean, value: ByteArray?): BatteryDecision = when {
    value != null && value.size == 1 && value[0].toInt() in 0..100 -> BatteryDecision.USE
    oppo -> BatteryDecision.STOP
    else -> BatteryDecision.SKIP // preserve the original Stylo behavior
}

/**
 * Record only evidence from a user-requested test, without retaining payloads. There is no
 * documented success code for 0x92. A matching prefix could also be an unrelated notification.
 */
internal class BuzzObservation {
    private var sentAt: Long? = null
    private var written = false
    private var prefix = false

    fun clear() {
        sentAt = null
        written = false
        prefix = false
    }

    fun start(now: Long) {
        clear()
        sentAt = now
    }

    fun written(): Boolean {
        if (sentAt == null || written) return false
        written = true
        return true
    }

    fun observe(now: Long, v: ByteArray): Boolean {
        val start = sentAt ?: return false
        if (prefix || now - start !in 0L..4000L || v.size < 3 ||
            v[0].toInt() != 0x2c || (v[1].toInt() and 255) != 0x92 || v[2].toInt() != 1) return false
        prefix = true
        return true
    }

    fun label(): String {
        if (sentAt == null) return ""
        val att = if (written) "ATT 写入成功" else "等待 ATT 写入结果"
        val reply = if (prefix) "观察到 92 同前缀通知" else "暂未见 92 同前缀通知"
        return "试震 · $att · $reply · 震动以手感为准 · "
    }
}

/** A stopped service must not keep consuming a new service's helper samples. */
internal fun readHelperLines(reader: BufferedReader, stopped: () -> Boolean, accept: (String, String) -> Unit) {
    while (!stopped()) {
        val line = reader.readLine() ?: break
        if (stopped()) break // stop can occur while blocked in readLine
        val parts = line.trim().split(Regex("\\s+"))
        if (parts.size == 2) accept(parts[0], parts[1])
    }
}
