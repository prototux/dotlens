package net.prototux.nothingeven.core.sim.ring

/**
 * Daily health payloads for [net.prototux.nothingeven.core.sim.RingSim.setHealth], laid out by hand from
 * `RING.md` "Commands" (not with the driver's decoder, so the sim checks it). HRV hourly records are taken as
 * `[hour u8]` + three u16s; all multi-byte values little-endian.
 */
object RingSimHealth {
    data class Hour(val hour: Int, val avg: Int, val max: Int, val min: Int)

    data class Slot(val slot: Int, val steps: Int, val activeKcal: Int, val totalKcal: Int)

    /** Heart rate, SpO2 or temperature: u8 values. */
    fun vitals(midnight: Long, tzMinutes: Int, at: Long, current: Int, hours: List<Hour>): ByteArray =
        Bytes().day(hours.size, tzMinutes, midnight).u32(at).u8(current).apply {
            hours.forEach { u8(it.hour).u8(it.avg).u8(it.max).u8(it.min) }
        }.done()

    /** HRV: the vitals layout with u16 values. */
    fun hrv(midnight: Long, tzMinutes: Int, at: Long, current: Int, hours: List<Hour>): ByteArray =
        Bytes().day(hours.size, tzMinutes, midnight).u32(at).u16(current).apply {
            hours.forEach { u8(it.hour).u16(it.avg).u16(it.max).u16(it.min) }
        }.done()

    fun activity(midnight: Long, tzMinutes: Int, slots: List<Slot>): ByteArray =
        Bytes().day(slots.size, tzMinutes, midnight).apply {
            slots.forEach { u8(it.slot).u16(it.steps).u16(it.activeKcal).u16(it.totalKcal) }
        }.done()

    private class Bytes {
        private val out = ArrayList<Byte>()

        fun u8(v: Int) = apply { out += v.toByte() }

        fun u16(v: Int) = apply { u8(v and 0xFF).u8((v ushr 8) and 0xFF) }

        fun u32(v: Long) = apply { for (i in 0..3) u8(((v ushr (8 * i)) and 0xFF).toInt()) }

        /** `[0] count [1..2] tz minutes s16 [3..6] local midnight`. */
        fun day(count: Int, tzMinutes: Int, midnight: Long) = u8(count).u16(tzMinutes and 0xFFFF).u32(midnight)

        fun done(): ByteArray = out.toByteArray()
    }
}
