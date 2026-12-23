package me.dearadi.yingjian.download

/** Short moving average over bytes actually downloaded. A resumed file starts a new sample. */
internal class DownloadSpeed {
    private var key: String? = null
    private var bytes = 0L
    private var time = 0L
    private var rate = 0L
    fun reset() { key = null }

    fun sample(id: String, total: Long, now: Long): Long {
        if (id != key || total < bytes || now < time) {
            key = id
            rate = 0
        } else {
            val interval = now - time
            if (interval < 350) return rate
            val speed = (total - bytes) * 1000 / interval
            rate = when {
                speed == 0L -> 0
                rate == 0L -> speed
                else -> (speed * 2 + rate) / 3
            }
        }
        bytes = total
        time = now
        return rate
    }
}
