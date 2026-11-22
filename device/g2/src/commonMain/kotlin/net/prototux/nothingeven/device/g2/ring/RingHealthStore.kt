package net.prototux.nothingeven.device.g2.ring

import net.prototux.nothingeven.core.device.HealthRecord

/**
 * Local persistence for what the ring syncs; no cloud (PLAN §4b). Implemented later in :core:data (D7
 * `health_sample`). Every sync re-sends the whole day, so a store keeps one row per
 * (metric, start, period) and a later copy of a bucket replaces the earlier one.
 */
interface RingHealthStore {
    suspend fun saveRecords(records: List<HealthRecord>)

    /** Sleep is kept raw until its layout is known ([SleepRecord]); one row per payload. */
    suspend fun saveSleep(record: SleepRecord)
}
