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

    companion object {
        /**
         * Keeps nothing: what the apps use until the health table exists (D7, the architect's call). The UI still
         * shows the session's records, which it collects from `RingDriver.health` into memory.
         */
        val NONE: RingHealthStore = object : RingHealthStore {
            override suspend fun saveRecords(records: List<HealthRecord>) = Unit

            override suspend fun saveSleep(record: SleepRecord) = Unit
        }
    }
}
