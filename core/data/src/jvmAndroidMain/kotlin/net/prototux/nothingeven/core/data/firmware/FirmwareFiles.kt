package net.prototux.nothingeven.core.data.firmware

import net.prototux.nothingeven.core.device.firmware.FirmwareFile
import java.io.ByteArrayInputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.ZipException
import java.util.zip.ZipInputStream

/** Builds [FirmwareFile]s: digests and, for a zip, its entries read into memory with size limits. */
object FirmwareFiles {
    /** Largest package accepted. Ours: G2 and R1 images are a few MB. */
    const val MAX_SIZE: Int = 64 * 1024 * 1024

    /** Limits on a zip's content, against zip bombs. Ours. */
    const val MAX_ENTRIES = 256
    const val MAX_UNZIPPED: Long = 128L * 1024 * 1024

    fun of(name: String, bytes: ByteArray): FirmwareFile =
        FirmwareFile(name, bytes, sha256(bytes), crc32(bytes), if (isZip(bytes)) unzip(bytes) else null)

    fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    fun crc32(bytes: ByteArray): Long = CRC32().apply { update(bytes) }.value

    private fun isZip(b: ByteArray) = b.size >= 4 && b[0] == 0x50.toByte() && b[1] == 0x4B.toByte() && b[2] == 3.toByte() && b[3] == 4.toByte()

    /** Null when the zip is malformed or over the limits: inspection then treats the file as a plain image. */
    private fun unzip(bytes: ByteArray): Map<String, ByteArray>? = try {
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            val out = LinkedHashMap<String, ByteArray>()
            var total = 0L
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) continue
                if (out.size >= MAX_ENTRIES) return null
                val data = readBounded(zip, MAX_UNZIPPED - total) ?: return null
                total += data.size
                out[entry.name] = data
            }
            out
        }
    } catch (e: ZipException) {
        null
    } catch (e: IOException) {
        null
    }

    /** Null when the entry is longer than [limit]. */
    private fun readBounded(zip: ZipInputStream, limit: Long): ByteArray? {
        val buffer = java.io.ByteArrayOutputStream()
        val chunk = ByteArray(64 * 1024)
        while (true) {
            val n = zip.read(chunk)
            if (n < 0) return buffer.toByteArray()
            if (buffer.size() + n > limit) return null
            buffer.write(chunk, 0, n)
        }
    }
}
