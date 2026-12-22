package io.github.ardyln.stylo2

/** Only accept samples taken after the click, on the same GATT object. */
internal class HidLease {
    private var owner: Any? = null
    private var since = 0L
    private var last = 0L
    private var nodes: String? = null
    var diagnostic = ""
        private set

    fun begin(connection: Any, now: Long) {
        clear()
        owner = connection
        since = now
    }

    fun clear() {
        owner = null
        nodes = null
        last = 0
        diagnostic = ""
    }

    fun waiting() = owner != null && nodes == null
    fun active() = owner != null
    fun valid(connection: Any, now: Long) =
        connection === owner && nodes != null && now - last in 0..5500L

    enum class Result { IGNORE, ACCEPT, RENEW, BLOCK }

    fun sample(connection: Any, now: Long, wire: String): Result {
        if (owner !== connection || wire.length > 80) return Result.IGNORE
        val fields = wire.split(':')
        val time = fields.firstOrNull()?.toLongOrNull() ?: return Result.IGNORE
        if (time <= since || time <= last || now - time !in 0..3000L) return Result.IGNORE
        if (fields.size !in listOf(4, 6) || fields[2].toIntOrNull() !in 0..9 ||
            fields[3].toIntOrNull() !in 0..9) return Result.IGNORE
        val reason = when (fields[1]) {
            "COUNT" -> "节点缺失或重复"
            "ID" -> "总线、VID、PID 或版本不符"
            "PATH" -> "未确认蓝牙 HID 父设备"
            "PAIR" -> "节点来源不一致"
            "EVENT" -> "缺少事件节点"
            "IO" -> "无法读取内核输入表"
            "OK" -> ""
            else -> return Result.IGNORE
        }
        diagnostic = "内核 鼠标 ${fields[2]} 键盘 ${fields[3]} $reason"
        if (reason.isNotEmpty() || fields.size != 6 || fields[2] != "1" || fields[3] != "1" ||
            fields[4] == fields[5] || fields.drop(4).any { !it.matches(Regex("[0-9]{1,9}")) }) return Result.BLOCK
        val pair = "${fields[4]}:${fields[5]}"
        val first = nodes == null
        if ((!first && (!valid(connection, now) || pair != nodes)) || (first && now - since > 6000L)) {
            diagnostic = "节点变化或核验超时"
            return Result.BLOCK
        }
        nodes = pair
        last = time
        return if (first) Result.ACCEPT else Result.RENEW
    }
}
