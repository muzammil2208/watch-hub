package com.watchhub.app.data

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import java.time.Instant
import java.time.ZoneId

/** One block of steps the user typed in. */
data class ManualEntry(val id: String, val start: Instant, val end: Instant, val count: Long)

/**
 * Steps added by hand, e.g. for walks taken while the watch was charging.
 *
 * They are saved in Health Connect as manual-entry step records owned by Watch Hub, so other
 * health apps can see them too, and can be deleted from here or from Health Connect.
 * Watch Hub counts them on top of the watch's steps, never de-duplicated against them.
 */
class ManualSteps(context: Context) {
    private val appContext = context.applicationContext
    private val client by lazy { HealthConnectClient.getOrCreate(appContext) }

    suspend fun canWrite(): Boolean =
        WRITE_PERMISSION in client.permissionController.getGrantedPermissions()

    suspend fun add(start: Instant, end: Instant, count: Long) {
        val zone = ZoneId.systemDefault().rules
        client.insertRecords(
            listOf(
                StepsRecord(
                    startTime = start,
                    startZoneOffset = zone.getOffset(start),
                    endTime = end,
                    endZoneOffset = zone.getOffset(end),
                    count = count,
                    metadata = Metadata.manualEntry(),
                )
            )
        )
    }

    suspend fun delete(id: String) {
        client.deleteRecords(StepsRecord::class, recordIdsList = listOf(id), clientRecordIdsList = emptyList())
    }

    /** Manual entries overlapping [from, to), newest first. */
    suspend fun list(from: Instant, to: Instant): List<ManualEntry> =
        readRecords(client, from, to, appContext.packageName).map { ManualEntry(it.metadata.id, it.startTime, it.endTime, it.count) }
            .sortedByDescending { it.start }

    companion object {
        val WRITE_PERMISSION: String = HealthPermission.getWritePermission(StepsRecord::class)

        /** True for steps the user typed in (as opposed to steps synced from the watch). */
        fun isManual(r: StepsRecord): Boolean = r.metadata.recordingMethod == Metadata.RECORDING_METHOD_MANUAL_ENTRY

        /** Watch Hub's manual step entries overlapping [from, to). */
        suspend fun readRecords(client: HealthConnectClient, from: Instant, to: Instant, packageName: String): List<StepsRecord> {
            val out = mutableListOf<StepsRecord>()
            var token: String? = null
            do {
                val r = client.readRecords(
                    ReadRecordsRequest(
                        StepsRecord::class,
                        TimeRangeFilter.between(from, to),
                        setOf(DataOrigin(packageName)),
                        pageSize = 1000,
                        pageToken = token,
                    )
                )
                out += r.records.filter(::isManual)
                token = r.pageToken
            } while (token != null)
            return out
        }
    }
}
