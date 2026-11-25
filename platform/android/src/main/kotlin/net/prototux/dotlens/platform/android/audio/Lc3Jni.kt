package net.prototux.nothingeven.platform.android.audio

import net.prototux.nothingeven.core.device.audio.Lc3DecoderFactory
import net.prototux.nothingeven.core.device.audio.Lc3Native
import net.prototux.nothingeven.core.device.audio.NativeLc3Decoder

/** liblc3 through the JNI shim in `platform/native/lc3`, built by externalNativeBuild into `libnelc3.so`. */
object Lc3Jni {
    @JvmStatic private external fun newDecoder(frameUs: Int, sampleRate: Int): Long
    @JvmStatic private external fun newEncoder(frameUs: Int, sampleRate: Int): Long
    @JvmStatic private external fun decode(handle: Long, frame: ByteArray?, offset: Int, length: Int, out: ShortArray): Int
    @JvmStatic private external fun encode(handle: Long, pcm: ShortArray, bytes: Int): ByteArray?
    @JvmStatic private external fun release(handle: Long)

    /** The loaded library, or why it is unavailable (an ABI the APK was not built for). */
    val library: Result<Lc3Native> by lazy {
        runCatching {
            System.loadLibrary("nelc3")
            Bridge
        }
    }

    /** Null when the library is unavailable: the caller falls back to the phone microphone. */
    fun decoders(): Lc3DecoderFactory? = library.getOrNull()?.let { native -> Lc3DecoderFactory { NativeLc3Decoder(native) } }

    private object Bridge : Lc3Native {
        override fun newDecoder(frameUs: Int, sampleRate: Int) = Lc3Jni.newDecoder(frameUs, sampleRate)
        override fun newEncoder(frameUs: Int, sampleRate: Int) = Lc3Jni.newEncoder(frameUs, sampleRate)
        override fun decode(handle: Long, frame: ByteArray?, offset: Int, length: Int, out: ShortArray) =
            Lc3Jni.decode(handle, frame, offset, length, out)
        override fun encode(handle: Long, pcm: ShortArray, bytes: Int) = Lc3Jni.encode(handle, pcm, bytes)
        override fun release(handle: Long) = Lc3Jni.release(handle)
    }
}
