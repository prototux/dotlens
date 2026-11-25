package net.prototux.dotlens.core.features.evenai.backend

import net.prototux.dotlens.core.device.audio.Pcm16k

/** The microphone blocks of one utterance as the one upload an STT provider takes. */
internal fun List<Pcm16k>.joined(): Pcm16k {
    val out = ShortArray(sumOf { it.samples.size })
    var i = 0
    for (block in this) {
        block.samples.copyInto(out, i)
        i += block.samples.size
    }
    return Pcm16k(out)
}
