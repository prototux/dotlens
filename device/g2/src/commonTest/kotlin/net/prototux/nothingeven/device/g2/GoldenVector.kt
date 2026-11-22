package net.prototux.nothingeven.device.g2

/** One entry of the JSON files in `testdata/vectors/`, flattened by `gen_kotlin.py`; kind-specific fields are in [extra]. */
internal class GoldenVector(
    val file: String,
    val name: String,
    val source: String,
    val dir: String,
    val lens: String?,
    val hex: String,
    val kind: String,
    val reencode: String?,
    val sid: Int?,
    val flags: Int?,
    val type: Int?,
    val seq: Int?,
    val command: Int?,
    val msgId: Int?,
    val payload: String?,
    val schemaMismatch: Boolean,
    val extra: Map<String, String>,
) {
    override fun toString(): String = "$file:$name"
}
