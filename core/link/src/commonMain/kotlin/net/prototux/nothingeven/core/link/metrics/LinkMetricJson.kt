package net.prototux.nothingeven.core.link.metrics

import net.prototux.nothingeven.core.link.LinkMetric
import net.prototux.nothingeven.core.link.WriteStatus
import kotlin.time.Instant

/**
 * One [LinkMetric] as one JSON object on one line (JSON Lines), for the H2 link checks (PLAN §5 P2: reconnects/h,
 * recoveries, heartbeat gaps). Format version [VERSION], a proposal (file formats are the architect's call):
 *
 * `{"v":1,"at":"2026-11-22T10:00:00Z","device":"g2","link":"R","metric":"AckLatency","latencyMs":54}`
 *
 * Common keys first, then the metric's own: `mtu`; `tx`/`rx`; `latencyMs`; `key`; `status` (+ `code`, `detail`,
 * `characteristic`, `size`, `max` when the status has them); `consecutive`; `cause`; `downtimeMs`. Durations are
 * whole milliseconds. Nothing personal is written: link names, counters, timings and GATT error texts only.
 */
object LinkMetricJson {
    const val VERSION = 1

    fun line(at: Instant, device: String, metric: LinkMetric): String = buildString {
        append("{\"v\":").append(VERSION)
        str("at", at.toString())
        str("device", device)
        str("link", metric.link.name)
        fields(metric)
        append('}')
    }

    /** Names are spelled out, not taken from the class, so a minified build writes the same lines. */
    private fun StringBuilder.fields(m: LinkMetric) {
        when (m) {
            is LinkMetric.MtuNegotiated -> metric("MtuNegotiated").num("mtu", m.mtu)
            is LinkMetric.PhyObserved -> metric("PhyObserved").str("tx", m.tx.name).str("rx", m.rx.name)
            is LinkMetric.AckLatency -> metric("AckLatency").num("latencyMs", m.latency.inWholeMilliseconds)
            is LinkMetric.UnmatchedAck -> metric("UnmatchedAck").num("key", m.key)
            is LinkMetric.WriteFailed -> metric("WriteFailed").status(m.status)
            is LinkMetric.BadTick -> metric("BadTick").num("consecutive", m.consecutive)
            is LinkMetric.Recovery -> metric("Recovery").str("cause", m.cause.name)
            is LinkMetric.Reconnected -> metric("Reconnected").num("downtimeMs", m.downtime.inWholeMilliseconds)
        }
    }

    private fun StringBuilder.metric(name: String): StringBuilder = str("metric", name)

    private fun StringBuilder.status(s: WriteStatus) {
        when (s) {
            WriteStatus.Ok -> str("status", "Ok")
            WriteStatus.NotConnected -> str("status", "NotConnected")
            is WriteStatus.UnknownCharacteristic -> str("status", "UnknownCharacteristic").str("characteristic", s.ch.characteristic.toString())
            is WriteStatus.TooLong -> str("status", "TooLong").num("size", s.size).num("max", s.max)
            is WriteStatus.Failed -> {
                str("status", "Failed")
                s.code?.let { num("code", it) }
                str("detail", s.detail)
            }
        }
    }

    private fun StringBuilder.num(key: String, value: Number): StringBuilder = append(",\"").append(key).append("\":").append(value)

    private fun StringBuilder.str(key: String, value: String): StringBuilder {
        append(",\"").append(key).append("\":\"")
        for (c in value) {
            when {
                c == '"' -> append("\\\"")
                c == '\\' -> append("\\\\")
                c == '\n' -> append("\\n")
                c == '\r' -> append("\\r")
                c == '\t' -> append("\\t")
                c < ' ' -> append("\\u").append(c.code.toString(16).padStart(4, '0'))
                else -> append(c)
            }
        }
        return append('"')
    }
}
