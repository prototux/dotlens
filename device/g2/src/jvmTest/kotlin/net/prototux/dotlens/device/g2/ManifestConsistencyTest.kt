package net.prototux.nothingeven.device.g2

import g2.service_id_def.SID
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import net.prototux.nothingeven.device.g2.protocol.ServiceTable

/** `proto/g2/manifest.toml` is the source of truth; [ServiceTable] must mirror it (PLAN §2.3). */
class ManifestConsistencyTest {
    @Test
    fun serviceTableMatchesTheManifest() {
        val manifest = readServices(repoFile("proto/g2/manifest.toml"))
        assertEquals(manifest.keys, ServiceTable.services.map { it.sid }.toSet(), "service ids")
        for (service in ServiceTable.services) {
            val m = manifest.getValue(service.sid)
            val at = "sid ${service.sid}"
            assertEquals(m.getValue("key"), service.key, at)
            assertEquals(m.getValue("name"), SID.fromValue(service.sid)?.name ?: "", at)
            val schema = service.schema
            if (schema == null) {
                assertEquals("", m.getValue("data_package"), "$at has no schema in ServiceTable")
                continue
            }
            val typeUrl = schema.adapter.typeUrl.orEmpty().substringAfter('/')
            assertEquals(m.getValue("proto_package"), typeUrl.substringBeforeLast('.'), at)
            assertEquals(m.getValue("data_package"), typeUrl.substringAfterLast('.'), at)
            assertEquals(m.getValue("command_enum"), schema.commandEnum.simpleName, at)
            assertEquals(m.getValue("heartbeat_command"), (schema.heartbeat as Enum<*>?)?.name ?: "", at)
        }
    }

    /**
     * The manifest uses a flat subset of TOML (`[[service]]` tables of `key = "string"` / `key = int`), read
     * here without a TOML dependency in :device:g2.
     */
    private fun readServices(file: File): Map<Int, Map<String, String>> {
        val tables = mutableListOf<MutableMap<String, String>>()
        for (raw in file.readLines()) {
            val line = raw.trim()
            when {
                line.isEmpty() || line.startsWith("#") -> {}
                line == "[[service]]" -> tables += mutableMapOf()
                tables.isEmpty() -> {} // top-level keys (schema_version, snapshot)
                else -> {
                    val key = line.substringBefore('=').trim()
                    val value = line.substringAfter('=').trim()
                    tables.last()[key] = if (value.startsWith('"')) value.substring(1, value.indexOf('"', 1)) else value
                }
            }
        }
        return tables.associateBy { it.getValue("sid").toInt() }
    }
}

/** A file of the repository, found by walking up from the test's working directory (the module dir). */
internal fun repoFile(path: String): File {
    var dir: File? = File(System.getProperty("user.dir")).absoluteFile
    while (dir != null) {
        val candidate = File(dir, path)
        if (candidate.exists()) return candidate
        dir = dir.parentFile
    }
    error("$path not found above ${System.getProperty("user.dir")}")
}
