package net.prototux.nothingeven.device.g2

import kotlin.test.Test
import kotlin.test.assertEquals

/** The vectors embedded by `gen_kotlin.py` must be the current content of the JSON files in `testdata/vectors/`. */
class GoldenVectorFilesTest {
    @Test
    fun embeddedVectorsAreUpToDate() {
        val dir = repoFile("testdata/vectors")
        val hexByName = dir.listFiles { f -> f.extension == "json" }.orEmpty().sortedBy { it.name }.flatMap { f ->
            val text = f.readText()
            val names = NAME.findAll(text).map { it.groupValues[1] }.toList()
            val hexes = HEX.findAll(text).map { it.groupValues[1] }.toList()
            check(names.size == hexes.size) { "${f.name}: every vector needs one name and one hex" }
            names.zip(hexes).map { (n, h) -> "${f.name}:$n" to h }
        }
        val embedded = GoldenVectors.all.map { "${it.file}:${it.name}" to it.hex }
        assertEquals(hexByName, embedded, "run python3 testdata/vectors/gen_kotlin.py")
    }

    private companion object {
        val NAME = Regex("\"name\":\\s*\"([^\"]+)\"")
        val HEX = Regex("\"hex\":\\s*\"([0-9a-f]+)\"")
    }
}
