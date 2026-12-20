package com.watchhub.app.ble

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.zip.CRC32
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** One whole message from the watch, after reassembly and decryption. */
class CmfMessage(val cmd1: Int, val cmd2: Int, val payload: ByteArray) {
    val command: CmfCommand? = CmfCommand.from(cmd1, cmd2)
    val name: String get() = command?.name ?: String.format("UNKNOWN_%04x_%04x", cmd1, cmd2)
}

/**
 * Frame format: F5 | len u16 | cmd1 u16 | chunkCount u16 | chunkIndex u16 | cmd2 u16 | body (len bytes),
 * all big-endian. Body = payload slice + CRC32 of that slice; AES-128-CBC/PKCS5 with a fixed IV
 * for every command except pairing and file transfers.
 */
object CmfCodec {
    private const val HEADER = 0xF5.toByte()
    private const val HEADER_SIZE = 11
    private val IV = byteArrayOf(
        0x50, 0x51, 0x52, 0x53, 0x54, 0x55, 0x56, 0x57,
        0x60, 0x61, 0x62, 0x63, 0x64, 0x65, 0x66, 0x5a,
    )

    /**
     * Byte order of the CRC32 trailer. The watch accepts little-endian (it rejects big-endian with
     * "restar…"); it still switches to whichever order incoming frames turn out to use.
     */
    @Volatile var crcLittleEndian = true

    fun sha256(vararg parts: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").run { parts.forEach { update(it) }; digest() }

    private fun crc(data: ByteArray, littleEndian: Boolean): ByteArray {
        val value = CRC32().apply { update(data) }.value.toInt()
        return ByteBuffer.allocate(4).order(if (littleEndian) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN)
            .putInt(value).array()
    }

    private fun aes(mode: Int, data: ByteArray, key: ByteArray): ByteArray =
        Cipher.getInstance("AES/CBC/PKCS5Padding").run {
            init(mode, SecretKeySpec(key, "AES"), IvParameterSpec(IV))
            doFinal(data)
        }

    private fun ByteArray.slices(size: Int): List<ByteArray> =
        if (isEmpty()) listOf(ByteArray(0)) else (indices step size).map { copyOfRange(it, minOf(it + size, this.size)) }

    /** Frames to write for [cmd]; [mtu] is the negotiated ATT MTU. */
    fun encode(cmd: CmfCommand, payload: ByteArray, key: ByteArray?, mtu: Int): List<ByteArray> =
        encode(cmd.cmd1, cmd.cmd2, cmd.encrypted, payload, key, mtu)

    fun encode(cmd1: Int, cmd2: Int, encrypted: Boolean, payload: ByteArray, key: ByteArray?, mtu: Int): List<ByteArray> {
        val maxWrite = mtu - 3
        val bodies: List<ByteArray> = if (encrypted) {
            val k = requireNotNull(key) { String.format("No session key for %04x/%04x", cmd1, cmd2) }
            if (payload.isEmpty()) {
                listOf(ByteArray(0))
            } else {
                val maxPayload = ((maxWrite - HEADER_SIZE) / 16) * 16 - 4 - 1
                payload.slices(maxPayload).map { aes(Cipher.ENCRYPT_MODE, it + crc(it, crcLittleEndian), k) }
            }
        } else {
            payload.slices(maxWrite - HEADER_SIZE - 4 - 2).map { it + crc(it, crcLittleEndian) }
        }
        return bodies.mapIndexed { i, body ->
            ByteBuffer.allocate(HEADER_SIZE + body.size).order(ByteOrder.BIG_ENDIAN)
                .put(HEADER)
                .putShort(body.size.toShort())
                .putShort(cmd1.toShort())
                .putShort(bodies.size.toShort())
                .putShort((i + 1).toShort())
                .putShort(cmd2.toShort())
                .put(body)
                .array()
        }
    }

    /**
     * Decrypts [body] with the first key that gives a valid CRC and returns the payload without
     * the CRC, or null if no key works.
     */
    fun decrypt(body: ByteArray, keys: List<ByteArray>): ByteArray? {
        for (key in keys) {
            val plain = runCatching { aes(Cipher.DECRYPT_MODE, body, key) }.getOrNull() ?: continue
            if (plain.size < 4) continue
            val data = plain.copyOfRange(0, plain.size - 4)
            val trailer = plain.copyOfRange(plain.size - 4, plain.size)
            when {
                trailer.contentEquals(crc(data, true)) -> { crcLittleEndian = true; return data }
                trailer.contentEquals(crc(data, false)) -> { crcLittleEndian = false; return data }
            }
        }
        return null
    }
}

/**
 * Turns notifications from one characteristic into whole messages: joins a frame split across
 * notifications, decrypts each chunk, and joins multi-chunk messages.
 */
class CmfDecoder(private val keys: () -> List<ByteArray>, private val onError: (String) -> Unit) {
    private val partial = ByteArrayOutputStream()
    private val chunks = HashMap<Long, ByteArrayOutputStream>()
    private val nextIndex = HashMap<Long, Int>()

    fun feed(value: ByteArray): CmfMessage? {
        val wasPartial = partial.size() > 0
        if (wasPartial) partial.write(value)
        val data = if (wasPartial) partial.toByteArray() else value

        if (data.isEmpty() || data[0] != 0xF5.toByte()) {
            partial.reset()
            onError("Frame without header (${data.size} bytes)")
            return null
        }
        if (data.size < 11) {
            if (!wasPartial) partial.write(value)
            return null
        }
        val buf = ByteBuffer.wrap(data).order(ByteOrder.BIG_ENDIAN)
        buf.get()
        val len = buf.short.toInt() and 0xffff
        // Plaintext frames from the watch leave out the 4-byte CRC although the length counts it.
        val peek = CmfCommand.from(
            ((data[3].toInt() and 0xff) shl 8) or (data[4].toInt() and 0xff),
            ((data[9].toInt() and 0xff) shl 8) or (data[10].toInt() and 0xff),
        )
        val needed = if (peek != null && !peek.encrypted) 11 + len - 4 else 11 + len
        if (data.size < needed) {
            if (!wasPartial) partial.write(value)
            return null
        }
        partial.reset()
        val cmd1 = buf.short.toInt() and 0xffff
        val count = buf.short.toInt() and 0xffff
        val index = buf.short.toInt() and 0xffff
        val cmd2 = buf.short.toInt() and 0xffff
        val body = data.copyOfRange(11, minOf(11 + len, data.size))
        val command = CmfCommand.from(cmd1, cmd2)

        val payload = when {
            len == 0 -> ByteArray(0)
            command != null && !command.encrypted -> body
            // AES output is always a multiple of 16 bytes; anything else is a plaintext frame.
            len % 16 != 0 -> body
            else -> CmfCodec.decrypt(body, keys()) ?: run {
                onError(String.format("Could not decrypt %04x/%04x (%d bytes)", cmd1, cmd2, len))
                return null
            }
        }

        if (count <= 1) return CmfMessage(cmd1, cmd2, payload)

        val id = (cmd1.toLong() shl 16) or cmd2.toLong()
        if (index == 1) {
            chunks[id] = ByteArrayOutputStream()
        } else if (nextIndex[id] != index) {
            onError(String.format("Chunk %d/%d of %04x/%04x out of order, dropped", index, count, cmd1, cmd2))
            return null
        }
        val out = chunks[id] ?: return null
        out.write(payload)
        if (index == count) {
            chunks.remove(id)
            nextIndex.remove(id)
            return CmfMessage(cmd1, cmd2, out.toByteArray())
        }
        nextIndex[id] = index + 1
        return null
    }
}
