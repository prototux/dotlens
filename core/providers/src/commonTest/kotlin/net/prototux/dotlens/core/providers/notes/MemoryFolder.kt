package net.prototux.nothingeven.core.providers.notes

/** A [NoteFolder] in memory; [touch] changes a file behind the back-end's back, as another app would. */
class MemoryFolder : NoteFolder {
    override val name = "memory"
    val texts = linkedMapOf<String, String>()
    private val mtimes = mutableMapOf<String, Long>()
    private var clock = 1_000L

    override suspend fun files() = texts.keys.map { file(it) }

    override suspend fun stat(name: String) = if (name in texts) file(name) else null

    override suspend fun read(name: String) = texts[name]

    override suspend fun write(name: String, text: String): FolderFile {
        writes++
        put(name, text)
        return file(name)
    }

    override suspend fun delete(name: String): Boolean = (texts.remove(name) != null).also { mtimes.remove(name) }

    /** Operations run as batches, and calls made outside one. */
    var batches = 0
    var writes = 0

    override suspend fun <T> batch(block: suspend (NoteFolder) -> T): T {
        batches++
        return block(this)
    }

    fun put(name: String, text: String) {
        texts[name] = text
        clock += 1_000
        mtimes[name] = clock
    }

    private fun file(name: String) = FolderFile(name, mtimes.getValue(name), texts.getValue(name).encodeToByteArray().size.toLong())
}
