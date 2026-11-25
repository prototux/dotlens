package net.prototux.nothingeven.core.data.db

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import net.prototux.nothingeven.core.device.HealthMetric
import net.prototux.nothingeven.core.device.HealthRecord

/**
 * The ring's health buckets (D7 `health_sample`), kept on the device only (PLAN §4b). A bucket synced again
 * replaces the stored one. Sleep records are not stored yet: their layout is unknown (:device:g2 `SleepRecord`).
 */
class HealthRepository internal constructor(private val db: NeDatabase, private val io: CoroutineContext) {
    /** Saves [records] in one transaction. */
    suspend fun save(records: List<HealthRecord>) {
        if (records.isEmpty()) return
        withContext(io) {
            db.healthSampleQueries.transaction {
                records.forEach { r ->
                    db.healthSampleQueries.upsert(
                        r.metric.name, r.start.toEpochMilliseconds(), r.period.inWholeMilliseconds, r.avg, r.max, r.min,
                    )
                }
            }
        }
    }

    /** Buckets of [metric] starting in [from, to), oldest first. */
    fun records(metric: HealthMetric, from: Instant, to: Instant): Flow<List<HealthRecord>> =
        db.healthSampleQueries.inRange(metric.name, from.toEpochMilliseconds(), to.toEpochMilliseconds()) { name, start, period, avg, max, min ->
            HealthRecord(HealthMetric.valueOf(name), instant(start), period.milliseconds, avg, max, min)
        }.asFlow().mapToList(io)

    /** Deletes the buckets that start before [before]. */
    suspend fun prune(before: Instant) {
        withContext(io) { db.healthSampleQueries.deleteBefore(before.toEpochMilliseconds()) }
    }
}
