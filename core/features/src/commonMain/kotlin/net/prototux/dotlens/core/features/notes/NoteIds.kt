package net.prototux.nothingeven.core.features.notes

import net.prototux.nothingeven.core.providers.notes.Note

/**
 * Short ids for the glasses (`NoteItem.noteId` is bytes of unknown maximum length; back-end ids are file names
 * or CalDAV hrefs): 8 hex digits of a hash of the back-end id, stable while the note exists. Collisions get a
 * suffix, in id order.
 */
internal class NoteIds(notes: List<Note>) {
    private val byWire: Map<String, Note>
    private val byBackend: Map<String, String>

    init {
        val wire = LinkedHashMap<String, Note>()
        for (n in notes.sortedBy { it.id }) {
            val base = hex(n.id)
            var id = base
            var k = 1
            while (id in wire) id = "$base-${k++}"
            wire[id] = n
        }
        byWire = wire
        byBackend = wire.entries.associate { it.value.id to it.key }
    }

    fun note(wireId: String): Note? = byWire[wireId]

    fun wire(n: Note): String = byBackend.getValue(n.id)

    private fun hex(id: String): String {
        var h = 0x811C9DC5.toInt()
        for (b in id.encodeToByteArray()) h = (h xor (b.toInt() and 0xFF)) * 0x01000193
        return h.toUInt().toString(16).padStart(8, '0')
    }
}
