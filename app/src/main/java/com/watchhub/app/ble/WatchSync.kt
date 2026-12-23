package com.watchhub.app.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.SecureRandom
import java.time.Instant
import java.time.ZoneId
import java.util.TimeZone
import java.util.UUID

/** Result of one direct sync. [healthConnect] is null when Watch Hub can't write to Health Connect. */
class SyncResult(val records: WatchRecords, val firmware: String?, val saved: Int, val healthConnect: Int?)

/**
 * Entry point for talking to the CMF Watch Pro 2 directly (no Nothing X): finds the watch, keeps
 * the pairing key, opens sessions, and saves synced records to Health Connect.
 */
@SuppressLint("MissingPermission")
class WatchSync(context: Context) {
    internal val appContext: Context = context.applicationContext
    private val prefs = appContext.getSharedPreferences("watch_ble", Context.MODE_PRIVATE)
    internal val raw = RawStore(appContext)

    fun findWatch(): BluetoothDevice? {
        val adapter = appContext.getSystemService(BluetoothManager::class.java)?.adapter ?: return null
        return adapter.bondedDevices.firstOrNull { (it.name ?: "").startsWith("CMF Watch Pro") }
    }

    fun hasKey(device: BluetoothDevice): Boolean = prefs.contains(keyName(device))
    fun hasAnyKey(): Boolean = prefs.all.keys.any { it.startsWith("k1_") }
    fun forgetKey(device: BluetoothDevice) = prefs.edit().remove(keyName(device)).apply()
    private fun keyName(d: BluetoothDevice) = "k1_" + d.address
    internal fun loadKey(d: BluetoothDevice): ByteArray? = prefs.getString(keyName(d), null)?.let(::unhex)
    internal fun saveKey(d: BluetoothDevice, k: ByteArray) = prefs.edit().putString(keyName(d), hex(k)).apply()

    /** Connects, signs in and runs the start-up step. Close the session when done. */
    suspend fun open(onLog: (String) -> Unit = {}): WatchSession {
        val log: (String) -> Unit = { line -> Log.i(TAG, line); onLog(line) }
        val device = findWatch() ?: throw IOException("No paired CMF Watch Pro found in Bluetooth settings")
        val s = WatchSession(this, device, log)
        try {
            s.open()
        } catch (e: Exception) {
            s.close()
            throw e
        }
        return s
    }

    /** One-off sync: connect, fetch, save, disconnect. */
    suspend fun run(onLog: (String) -> Unit): SyncResult {
        val s = open(onLog)
        try {
            return s.sync()
        } finally {
            s.close()
        }
    }

    /**
     * Re-reads the whole raw backup (so step intervals stay consistent) and saves the last 3 days
     * into Health Connect. Returns the number of records saved, or null without permission.
     */
    suspend fun saveToHealthConnect(log: (String) -> Unit = {}): Int? {
        val writer = HealthWriter(appContext)
        if (!runCatching { writer.canWrite() }.getOrDefault(false)) {
            log("Not saved to Health Connect: Watch Hub isn't allowed to write there yet")
            return null
        }
        val all = WatchRecords()
        raw.readAll().forEach { all.add(it) }
        all.deduped()
        val from = System.currentTimeMillis() / 1000 - 3 * 24 * 3600
        val n = writer.write(all, fromSec = from)
        val w = runCatching { writer.writeWorkouts(Workouts.all(appContext).filter { it.end >= from }) }.getOrDefault(0)
        log("Saved $n records and $w workouts to Health Connect")
        return n
    }

    companion object {
        const val TAG = "WatchHubBle"
        const val A5: Byte = 0xa5.toByte()
        val CMD_READ: UUID = UUID.fromString("0000fff1-0000-1000-8000-00805f9b34fb")
        val CMD_WRITE: UUID = UUID.fromString("0000fff2-0000-1000-8000-00805f9b34fb")
        val DATA_READ: UUID = UUID.fromString("02f00000-0000-0000-0000-00000000ffe2")
        val DATA_WRITE: UUID = UUID.fromString("02f00000-0000-0000-0000-00000000ffe1")
        val SHELL_WRITE: UUID = UUID.fromString("77d4ff01-2fe2-2334-0d35-9ccd078f529c")
        val SHELL_READ: UUID = UUID.fromString("77d4ff02-2fe2-2334-0d35-9ccd078f529c")

        fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
        fun unhex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }
}

/**
 * One authenticated connection to the watch. Can stay open: [sync] may be called repeatedly,
 * health records the watch pushes at any time are saved to the raw backup, and [closed]
 * completes when the link drops.
 */
@SuppressLint("MissingPermission")
class WatchSession internal constructor(
    private val owner: WatchSync,
    private val device: BluetoothDevice,
    private val log: (String) -> Unit,
) {
    private val client = GattClient(owner.appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val messages = Channel<CmfMessage>(Channel.UNLIMITED)
    private val shell = Channel<String>(Channel.UNLIMITED)
    private val lock = Mutex()
    private var k1: ByteArray? = owner.loadKey(device)
    private var sessionKey: ByteArray? = k1
    private val decoders = listOf(WatchSync.CMD_READ, WatchSync.DATA_READ)
        .associateWith { CmfDecoder({ listOfNotNull(sessionKey, k1) }) { log("! $it") } }

    @Volatile private var collecting: WatchRecords? = null
    @Volatile private var savedThisSync = 0

    var firmware: String? = null
        private set
    @Volatile var battery: Int? = null
        private set
    @Volatile var charging = false
        private set

    /** Called when the watch asks for a sync itself (e.g. after the user syncs on the watch). */
    var onWatchRequestsSync: (() -> Unit)? = null

    /** Called for every message the watch sends on its own (find phone, music buttons, ...). */
    var onWatchEvent: ((CmfMessage) -> Unit)? = null

    /** Sends one command to the watch (encrypted with the session key). */
    suspend fun command(cmd: CmfCommand, payload: ByteArray = byteArrayOf()) = send(cmd, payload)

    /** Sends any (cmd1, cmd2) pair, known or not. Used for queued commands and protocol probes. */
    suspend fun command(o: Outgoing) {
        val key = if (o.encrypted) sessionKey else null
        for (frame in CmfCodec.encode(o.cmd1, o.cmd2, o.encrypted, o.payload, key, client.mtu)) client.write(WatchSync.CMD_WRITE, frame)
    }

    /** Writes a plaintext file piece on the data characteristic, 160 bytes per frame like Nothing X. */
    suspend fun dataChunk(cmd: CmfCommand, payload: ByteArray) {
        for (frame in CmfCodec.encode(cmd, payload, null, FILE_FRAME_MTU)) client.write(WatchSync.DATA_WRITE, frame)
    }

    /** Sends an encrypted command on the data characteristic (file-transfer set-up). */
    private suspend fun sendData(cmd: CmfCommand, payload: ByteArray) {
        for (frame in CmfCodec.encode(cmd, payload, sessionKey, client.mtu)) client.write(WatchSync.DATA_WRITE, frame)
    }

    val closed: Deferred<Unit> get() = client.disconnected
    val name: String get() = device.name ?: "CMF Watch Pro"

    init {
        scope.launch {
            for ((uuid, value) in client.notifications) {
                if (uuid == WatchSync.SHELL_READ) {
                    shell.trySend(String(value).trim())
                    continue
                }
                val m = decoders[uuid]?.feed(value) ?: continue
                Log.d("WatchHubBleRaw", "decoded ${m.name}" +
                    (if (m.command?.name?.startsWith("AUTH") != true) " payload ${WatchSync.hex(m.payload).take(160)}" else ""))
                if (m.command?.isHealthData == true || m.command == null) {
                    owner.raw.append(m) // saved before anything else touches it
                    savedThisSync++
                    collecting?.add(m)
                }
                when (m.command) {
                    CmfCommand.BATTERY -> if (m.payload.isNotEmpty()) {
                        battery = m.payload[0].toInt() and 0xff
                        charging = m.payload.getOrNull(1)?.toInt() == 1
                    }
                    CmfCommand.TRIGGER_SYNC -> onWatchRequestsSync?.invoke()
                    else -> {}
                }
                runCatching { onWatchEvent?.invoke(m) }
                messages.trySend(m)
            }
        }
    }

    private suspend fun send(cmd: CmfCommand, payload: ByteArray = byteArrayOf()) {
        val key = if (cmd.encrypted) sessionKey else null
        for (frame in CmfCodec.encode(cmd, payload, key, client.mtu)) client.write(WatchSync.CMD_WRITE, frame)
    }

    private suspend fun expect(timeoutMs: Long, vararg want: CmfCommand): CmfMessage = withTimeout(timeoutMs) {
        var found: CmfMessage? = null
        while (found == null) {
            val m = messages.receive()
            val c = m.command
            if (c == CmfCommand.AUTH_FAILED) throw AuthFailed(WatchSync.hex(m.payload))
            if (c != null && c in want) found = m
        }
        found
    }

    /** First-time pairing: the watch hands out its app secret over the shell characteristic. */
    private suspend fun pair(): ByteArray {
        if (!client.has(WatchSync.SHELL_WRITE)) throw IOException("Watch does not offer pairing without Nothing X")
        log("Pairing with the watch… (confirm on the watch if it asks)")
        client.write(WatchSync.SHELL_WRITE, "AT GETSECRET".toByteArray())
        val reply = withTimeoutOrNull(8_000) { shell.receive() } ?: throw IOException("Watch did not answer the pairing request")
        if (!reply.startsWith("GETSECRET:") || !reply.endsWith(",OK") || reply.length < 42) {
            throw IOException("Unexpected pairing answer from the watch")
        }
        val secret = WatchSync.unhex(reply.substring(10, 42))
        val r1 = ByteArray(16).also { SecureRandom().nextBytes(it) }
        // Each request makes the watch pick a new random value, so only repeat if no answer came.
        var reply2: CmfMessage? = null
        for (attempt in 1..2) {
            send(CmfCommand.AUTH_PAIR_REQUEST, r1 + CmfCodec.sha256(r1, secret))
            reply2 = runCatching { expect(6_000, CmfCommand.AUTH_PAIR_REPLY) }.getOrNull()
            if (reply2 != null) break
        }
        val p = reply2?.payload ?: throw IOException("Watch did not answer the pairing request")
        if (p.size < 48) throw IOException("Pairing answer too short")
        val r2 = p.copyOfRange(0, 16)
        if (!p.copyOfRange(16, 48).contentEquals(CmfCodec.sha256(r2, secret))) throw IOException("Watch's pairing signature did not match")
        val key = CmfCodec.sha256(r1, r2, secret).copyOfRange(0, 16)
        owner.saveKey(device, key)
        log("Paired. Key saved on this phone.")
        return key
    }

    private suspend fun authenticate() {
        sessionKey = k1
        // The watch answers a wrong checksum order with "restar…"; retry once with the other order.
        for (attempt in 0..1) {
            send(CmfCommand.AUTH_PHONE_NAME, byteArrayOf(WatchSync.A5) + Build.MODEL.toByteArray())
            try {
                expect(30_000, CmfCommand.AUTH_WATCH_MAC) // long wait: the watch may ask the user to confirm
                break
            } catch (e: AuthFailed) {
                if (attempt == 1) throw e
                CmfCodec.crcLittleEndian = !CmfCodec.crcLittleEndian
            }
        }
        send(CmfCommand.AUTH_NONCE_REQUEST, byteArrayOf(WatchSync.A5))
        val nonce = expect(8_000, CmfCommand.AUTH_NONCE_REPLY).payload
        sessionKey = CmfCodec.sha256(nonce, k1!!).copyOfRange(0, 16)
        send(CmfCommand.AUTHENTICATED_CONFIRM_REQUEST, byteArrayOf(WatchSync.A5))
        expect(8_000, CmfCommand.AUTHENTICATED_CONFIRM_REPLY)
    }

    internal suspend fun open() = withContext(Dispatchers.IO) {
        log("Connecting to $name…")
        client.connect(device)
        log("Connected")
        client.enableNotifications(WatchSync.CMD_READ)
        client.enableNotifications(WatchSync.DATA_READ)
        if (client.has(WatchSync.SHELL_READ)) client.enableNotifications(WatchSync.SHELL_READ)

        if (k1 == null) k1 = pair()
        authenticate()
        log("Signed in to the watch")

        // Start-up step: set the clock (current time, never the past) and the 12/24-hour format.
        // Without it the watch hands over no records.
        val now = System.currentTimeMillis()
        if (now > 1_767_225_600_000L) { // sanity check: the phone clock is after 2026-01-01
            val tz = TimeZone.getDefault().getOffset(now)
            send(CmfCommand.TIME, ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putInt((now / 1000).toInt()).putInt(tz).array())
        }
        send(CmfCommand.TIME_FORMAT, byteArrayOf(if (android.text.format.DateFormat.is24HourFormat(owner.appContext)) 0x00 else 0x01))

        firmware = runCatching {
            send(CmfCommand.FIRMWARE_VERSION_GET)
            val fw = expect(4_000, CmfCommand.FIRMWARE_VERSION_RET).payload
            // Four bytes, one per version part: 01 00 00 49 = 1.0.0.73
            if (fw.size == 4) fw.joinToString(".") { (it.toInt() and 0xff).toString() }
            else String(fw).filter { it.code in 32..126 }.trim()
        }.getOrNull()
        firmware?.let { log("Watch firmware $it") }
    }

    /** Fetches what the watch collected since its last sync and saves it. */
    suspend fun sync(): SyncResult = lock.withLock {
        withContext(Dispatchers.IO) {
            val records = WatchRecords()
            collecting = records
            savedThisSync = 0
            try {
                log("Fetching health data…")
                send(CmfCommand.ACTIVITY_FETCH_1, byteArrayOf(WatchSync.A5))
                withTimeout(180_000) {
                    while (true) {
                        // Up to 30 s for each next message; the watch signals the end itself.
                        val m = withTimeoutOrNull(30_000) { messages.receive() }
                            ?: throw IOException("Watch stopped sending data before finishing")
                        when (m.command) {
                            CmfCommand.ACTIVITY_FETCH_ACK_1 -> when (m.payload.firstOrNull()?.toInt()) {
                                1 -> send(CmfCommand.ACTIVITY_FETCH_2, byteArrayOf(WatchSync.A5))
                                2 -> return@withTimeout
                            }
                            CmfCommand.ACTIVITY_FETCH_ACK_2 -> {
                                val ts = ByteBuffer.wrap(m.payload).order(ByteOrder.LITTLE_ENDIAN).int.toLong()
                                log("Watch has records up to ${Instant.ofEpochSecond(ts).atZone(ZoneId.systemDefault()).toLocalTime()}")
                            }
                            else -> if (m.command?.isHealthData == true) log("Received ${m.name} (${m.payload.size} bytes)")
                        }
                    }
                }
                // Also ask for stored workout summaries (found on a Watch Pro 2: 0057/0002; the reply
                // comes as WORKOUT_SUMMARY and is empty when there are none).
                runCatching {
                    command(Outgoing(0x0057, 0x0002, true, byteArrayOf()))
                    withTimeoutOrNull(4_000) {
                        while (true) {
                            val m = messages.receive()
                            if (m.command == CmfCommand.WORKOUT_SUMMARY || m.command == CmfCommand.WORKOUT_SUMMARY_V3) {
                                if (m.payload.isNotEmpty()) log("Received ${m.name} (${m.payload.size} bytes)")
                                break
                            }
                        }
                    }
                }
            } finally {
                collecting = null
            }
            val saved = savedThisSync
            log("Sync finished · $saved messages saved")
            records.battery = records.battery ?: battery
            records.charging = charging
            records.deduped()
            val hc = owner.saveToHealthConnect(log)
            SyncResult(records, firmware, saved, hc)
        }
    }

    // ---------- settings read from the watch (formats learned from Nothing X) ----------

    /** Sends [cmd] and waits for [reply]. */
    private suspend fun request(cmd: CmfCommand, payload: ByteArray, reply: CmfCommand): ByteArray = lock.withLock {
        withContext(Dispatchers.IO) {
            send(cmd, payload)
            expect(6_000, reply).payload
        }
    }

    suspend fun widgets(): WidgetLayout {
        val p = request(CmfCommand.WIDGETS, byteArrayOf(0), CmfCommand.WIDGETS_REPLY)
        return WidgetLayout.parse(p) ?: throw IOException("Unexpected widget layout (${WatchSync.hex(p)})")
    }

    suspend fun setWidgets(layout: WidgetLayout) {
        require(layout.pages.isNotEmpty() && layout.pages.all { it.slots.size in 1..WidgetLayout.MAX_PER_PAGE })
        val ack = request(CmfCommand.WIDGETS, layout.encode(), CmfCommand.WIDGETS_REPLY)
        if (ack.firstOrNull()?.toInt() != 0) throw IOException("The watch refused the widgets (${WatchSync.hex(ack)})")
    }

    suspend fun quickReplies(): List<String> {
        val p = request(CmfCommand.QUICK_REPLIES, byteArrayOf(0), CmfCommand.QUICK_REPLIES_REPLY)
        return QuickReplies.parse(p) ?: throw IOException("Unexpected quick replies (${WatchSync.hex(p)})")
    }

    suspend fun setQuickReplies(list: List<String>) {
        require(list.isNotEmpty())
        val ack = request(CmfCommand.QUICK_REPLIES, QuickReplies.encode(list), CmfCommand.QUICK_REPLIES_REPLY)
        if (ack.firstOrNull()?.toInt() != 0) throw IOException("The watch refused the quick replies (${WatchSync.hex(ack)})")
    }

    /** Do Not Disturb right now: on or off. */
    suspend fun doNotDisturb(): Boolean =
        request(CmfCommand.DO_NOT_DISTURB_GET, byteArrayOf(0), CmfCommand.DO_NOT_DISTURB).firstOrNull()?.toInt() == 1

    suspend fun setDoNotDisturb(on: Boolean) {
        request(CmfCommand.DO_NOT_DISTURB, byteArrayOf(if (on) 1 else 0), CmfCommand.DO_NOT_DISTURB_ACK)
    }

    // ---------- watch faces ----------

    /** Installed faces, as the watch reports them. */
    suspend fun watchFaces(): WatchFaceList = lock.withLock {
        withContext(Dispatchers.IO) {
            send(CmfCommand.WATCHFACE_LIST_GET)
            val p = expect(5_000, CmfCommand.WATCHFACE_LIST_REPLY).payload
            WatchFaceList.parse(p) ?: throw IOException("Unexpected watch face list (${WatchSync.hex(p)})")
        }
    }

    /**
     * Shows installed face [index]. Reads the list again and sends it back unchanged except for
     * the selected index: a list with fewer faces would delete the missing ones from the watch.
     */
    suspend fun selectWatchFace(index: Int) = lock.withLock {
        withContext(Dispatchers.IO) {
            send(CmfCommand.WATCHFACE_LIST_GET)
            val raw = expect(5_000, CmfCommand.WATCHFACE_LIST_REPLY).payload
            val list = WatchFaceList.parse(raw) ?: throw IOException("Unexpected watch face list")
            require(index in list.ids.indices) { "No face $index" }
            val out = raw.copyOf()
            out[1] = index.toByte()
            check(WatchFaceList.parse(out)?.ids == list.ids) // same faces, same order
            send(CmfCommand.WATCHFACE_LIST_SET, out)
            val ack = expect(5_000, CmfCommand.WATCHFACE_LIST_REPLY).payload
            if (ack.firstOrNull()?.toInt() != 0) throw IOException("The watch refused (${WatchSync.hex(ack)})")
        }
    }

    /**
     * Removes the one face with [id]. The watch deletes whatever a new list leaves out, so this
     * reads the list, drops exactly that entry, checks the rest is unchanged, and reads it back.
     */
    suspend fun removeWatchFace(id: Int) = lock.withLock {
        withContext(Dispatchers.IO) {
            suspend fun read(): ByteArray { send(CmfCommand.WATCHFACE_LIST_GET); return expect(5_000, CmfCommand.WATCHFACE_LIST_REPLY).payload }
            val raw = read()
            val list = WatchFaceList.parse(raw) ?: throw IOException("Unexpected watch face list")
            val at = list.ids.indexOf(id)
            require(at >= 0) { "That face isn't on the watch" }
            require(list.ids.size > 1) { "The watch needs at least one face" }
            require(list.ids.count { it == id } == 1 && raw.size == 4 + list.ids.size * 4) { "Unexpected watch face list" }
            val out = raw.copyOfRange(0, 4 + at * 4) + raw.copyOfRange(8 + at * 4, raw.size)
            out[1] = (if (list.current > at) list.current - 1 else if (list.current == at) 0 else list.current).toByte()
            out[2] = (list.ids.size - 1).toByte()
            val rest = list.ids - id
            check(WatchFaceList.parse(out)?.ids == rest)
            send(CmfCommand.WATCHFACE_LIST_SET, out)
            val ack = expect(5_000, CmfCommand.WATCHFACE_LIST_REPLY).payload
            if (ack.firstOrNull()?.toInt() != 0) throw IOException("The watch refused (${WatchSync.hex(ack)})")
            if (WatchFaceList.parse(read())?.ids != rest) throw IOException("The watch's face list isn't what was expected")
        }
    }

    /**
     * Installs a face file. The watch drives the transfer: it asks for each piece by offset and
     * length, and the phone answers with plain (unencrypted) data on the data characteristic.
     */
    suspend fun installWatchFace(file: ByteArray, faceId: Int, onProgress: (Int) -> Unit) = lock.withLock {
        withContext(Dispatchers.IO) {
            sendData(CmfCommand.WATCHFACE_INIT_1_REQUEST, byteArrayOf(WatchSync.A5))
            val r1 = expect(10_000, CmfCommand.WATCHFACE_INIT_1_REPLY).payload
            if (r1.firstOrNull()?.toInt() != 1) throw IOException("The watch isn't ready for a face (${WatchSync.hex(r1)})")
            // As Nothing X does: 02, 4 zero bytes, the face's list entry (id, 01, 00, 00), size (LE).
            val init = ByteBuffer.allocate(13).order(ByteOrder.LITTLE_ENDIAN)
                .put(2).putInt(0).put(faceId.toByte()).put(1).put(0).put(0).putInt(file.size).array()
            sendData(CmfCommand.WATCHFACE_INSTALL_INFO, init)
            val r2 = expect(10_000, CmfCommand.WATCHFACE_INSTALL_INFO_REPLY).payload
            if (r2.firstOrNull()?.toInt() == 0x0a) throw IOException("the watch has no room. Remove a face first.")
            if (r2.firstOrNull()?.toInt() != 1) throw IOException("The watch refused the face (${WatchSync.hex(r2)})")
            withTimeout(10 * 60_000L) {
                while (true) {
                    val m = expect(30_000, CmfCommand.DATA_CHUNK_REQUEST_WATCHFACE, CmfCommand.WATCHFACE_FINISH_ACK_1)
                    if (m.command == CmfCommand.WATCHFACE_FINISH_ACK_1) {
                        if (m.payload.firstOrNull()?.toInt() != 1) throw IOException("the watch didn't accept the file (${WatchSync.hex(m.payload)})")
                        onProgress(100)
                        break
                    }
                    val b = ByteBuffer.wrap(m.payload).order(ByteOrder.BIG_ENDIAN)
                    val offset = b.int
                    val length = b.int
                    val progress = if (b.hasRemaining()) b.get().toInt() and 0xff else 0
                    val end = minOf(file.size, offset + length)
                    if (offset < 0 || offset >= file.size) throw IOException("The watch asked for offset $offset of ${file.size}")
                    dataChunk(CmfCommand.DATA_CHUNK_WRITE_WATCHFACE, file.copyOfRange(offset, end))
                    onProgress(progress.coerceIn(0, 99))
                }
            }
        }
    }

    fun close() {
        client.close()
        scope.cancel()
    }

    private companion object {
        /** Gives 160-byte file slices per frame: mtu - 3 - 11 header - 4 CRC - 2 = 160. */
        const val FILE_FRAME_MTU = 180
    }

    private class AuthFailed(val code: String) : IOException("The watch refused authentication (code $code)")
}
