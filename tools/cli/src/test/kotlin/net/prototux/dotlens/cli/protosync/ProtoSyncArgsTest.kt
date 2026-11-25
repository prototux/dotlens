package net.prototux.nothingeven.cli.protosync

import java.nio.file.Paths
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProtoSyncArgsTest {
    @Test
    fun anAppFileAloneUsesEveryDefault() {
        assertEquals(ProtoSyncArgs(Paths.get("app.xapk")), ProtoSyncArgs.parse(listOf("app.xapk")))
    }

    @Test
    fun everyOptionIsRead() {
        val parsed = ProtoSyncArgs.parse(
            listOf("--check", "app.apk", "--version", "2.5.0", "--work", "/w", "--previous", "none", "--repo", "/r"),
        )
        assertEquals(
            ProtoSyncArgs(Paths.get("app.apk"), "2.5.0", Paths.get("/w"), "none", Paths.get("/r"), check = true),
            parsed,
        )
    }

    @Test
    fun wrongShapesAreRefused() {
        for (args in listOf(
            emptyList(),
            listOf("a.xapk", "b.xapk"),
            listOf("a.xapk", "--version"),
            listOf("a.xapk", "--version", "--check"),
            listOf("a.xapk", "--version", "2.x"),
            listOf("a.xapk", "-v"),
        )) {
            assertNull(ProtoSyncArgs.parse(args), "$args")
        }
    }

    @Test
    fun versionsLookLikeTheSnapshotDirectories() {
        assertTrue(ProtoSyncArgs.isVersion("2.4.1"))
        assertTrue(ProtoSyncArgs.isVersion("2.4.10"))
        assertFalse(ProtoSyncArgs.isVersion("2"))
        assertFalse(ProtoSyncArgs.isVersion("2.4.1-beta"))
    }
}
