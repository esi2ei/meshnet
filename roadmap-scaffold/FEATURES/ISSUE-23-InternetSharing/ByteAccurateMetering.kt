package com.meshnet.app.roadmap

/** Monotonic, per-session byte counters. These values are diagnostic until a consented public relay exists. */
data class MeteringCounter(
    val sessionId: String,
    val bytesUp: Long,
    val bytesDown: Long,
    val sequence: Long,
    val updatedAt: Long = 0L
)

enum class MeteringDirection { UPLOAD, DOWNLOAD }

object ByteAccurateMetering {
    fun apply(previous: MeteringCounter?, next: MeteringCounter): MeteringCounter? {
        if (!RoadmapPrimitives.isIdentifier(next.sessionId, 96) ||
            next.bytesUp < 0 || next.bytesDown < 0 || next.sequence <= 0 || next.updatedAt < 0) return null
        if (previous != null && (
                previous.sessionId != next.sessionId ||
                    previous.sequence == Long.MAX_VALUE || next.sequence != previous.sequence + 1L ||
                    next.bytesUp < previous.bytesUp || next.bytesDown < previous.bytesDown ||
                    next.updatedAt < previous.updatedAt
                )) return null
        if (previous == null && next.sequence != 1L) return null
        return next
    }

    fun increment(
        previous: MeteringCounter?,
        sessionId: String,
        direction: MeteringDirection,
        payloadBytes: Long,
        now: Long
    ): MeteringCounter? {
        if (payloadBytes <= 0L || now <= 0L) return null
        val current = previous ?: MeteringCounter(sessionId, 0L, 0L, 0L, 0L)
        if (current.sessionId != sessionId || current.sequence == Long.MAX_VALUE) return null
        val totals = try {
            when (direction) {
                MeteringDirection.UPLOAD -> Math.addExact(current.bytesUp, payloadBytes) to current.bytesDown
                MeteringDirection.DOWNLOAD -> current.bytesUp to Math.addExact(current.bytesDown, payloadBytes)
            }
        } catch (_: ArithmeticException) {
            return null
        }
        return apply(
            if (previous == null) null else previous,
            MeteringCounter(sessionId, totals.first, totals.second, current.sequence + 1L, now)
        )
    }

    fun total(counter: MeteringCounter): Long? =
        runCatching { Math.addExact(counter.bytesUp, counter.bytesDown) }.getOrNull()
}
