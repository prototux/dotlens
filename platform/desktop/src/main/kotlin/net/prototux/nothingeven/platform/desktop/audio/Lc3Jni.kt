package net.prototux.nothingeven.platform.desktop.audio

import java.nio.file.Files
import java.nio.file.StandardCopyOption
import net.prototux.nothingeven.core.device.audio.Lc3DecoderFactory
import net.prototux.nothingeven.core.device.audio.Lc3Native
import net.prototux.nothingeven.core.device.audio.NativeLc3Decoder

/**
 * liblc3 through the JNI shim in `platform/native/lc3`, compiled for the host by the `buildLc3Host` task and
 * bundled as a resource. A JVM cannot load a library from inside a jar, so it is copied to a private temp file.
 */
object Lc3Jni {
    @JvmStatic private external fun newDecoder(frameUs: Int, sampleRate: Int): Long
    @JvmStatic private external fun newEncoder(frameUs: Int, sampleRate: Int): Long
    @JvmStatic private external fun decode(handle: Long, frame: ByteArray?, offset: Int, length: Int, out: ShortArray): Int
    @JvmStatic private external fun encode(handle: Long, pcm: ShortArray, bytes: Int): ByteArray?
    @JvmStatic private external fun release(handle: Long)

    /** The loaded library, or why it is unavailable (no build for this OS or CPU, a broken file). */
    val library: Result<Lc3Native> by lazy {
        runCatching {
            load()
            Bridge
        }
    }

    /** Null when the library is unavailable: the caller falls back to the desktop microphone. */
    fun decoders(): Lc3DecoderFactory? = library.getOrNull()?.let { native -> Lc3DecoderFactory { NativeLc3Decoder(native) } }

    private fun load() {
        val resource = "/native/${hostDir()}/$FILE"
        val file = Files.createTempFile("nelc3-", ".so") // owner-only permissions on POSIX
        file.toFile().deleteOnExit()
        val input = Lc3Jni::class.java.getResourceAsStream(resource) ?: error("$resource is not bundled")
        input.use { Files.copy(it, file, StandardCopyOption.REPLACE_EXISTING) }
        System.load(file.toAbsolutePath().toString())
    }

    private fun hostDir(): String {
        val os = System.getProperty("os.name")
        val arch = System.getProperty("os.arch")
        if (os == "Linux" && arch in setOf("amd64", "x86_64")) return "linux-x86_64"
        throw UnsupportedOperationException("no LC3 build for $os/$arch")
    }

    private object Bridge : Lc3Native {
        override fun newDecoder(frameUs: Int, sampleRate: Int) = Lc3Jni.newDecoder(frameUs, sampleRate)
        override fun newEncoder(frameUs: Int, sampleRate: Int) = Lc3Jni.newEncoder(frameUs, sampleRate)
        override fun decode(handle: Long, frame: ByteArray?, offset: Int, length: Int, out: ShortArray) =
            Lc3Jni.decode(handle, frame, offset, length, out)
        override fun encode(handle: Long, pcm: ShortArray, bytes: Int) = Lc3Jni.encode(handle, pcm, bytes)
        override fun release(handle: Long) = Lc3Jni.release(handle)
    }

    private const val FILE = "libnelc3.so"
}
