package net.prototux.nothingeven.device.g2.firmware

import net.prototux.nothingeven.device.g2.frame.ProtoPeek

/**
 * What a Nordic Secure DFU zip says about itself: the parts its `manifest.json` lists and, from each part's init
 * packet (`.dat`), the firmware and hardware versions. The init packet layout is Nordic's public `dfu-cc.proto`
 * (nRF5 SDK): `Packet{1 command | 2 signed_command{1 command}}`, `Command{2 init}`,
 * `InitCommand{1 fw_version, 2 hw_version, 4 type}`. Unverified against the R1's own zip until capture C17.
 */
internal object NordicPackage {
    const val MANIFEST = "manifest.json"

    /** `manifest.json` keys, in the order Nordic's library sends them. */
    private val PART_KEYS = listOf("softdevice_bootloader", "softdevice", "bootloader", "application")

    class Part(val kind: String, val binFile: String?, val datFile: String?, val init: InitCommand?)

    class InitCommand(val fwVersion: Long?, val hwVersion: Long?, val type: Long?)

    /** Parts in the manifest; empty when it lists none we know. */
    fun parts(manifest: String, entries: Map<String, ByteArray>): List<Part> = PART_KEYS.mapNotNull { kind ->
        val block = section(manifest, kind) ?: return@mapNotNull null
        val bin = value(block, "bin_file")
        val dat = value(block, "dat_file")
        Part(kind, bin, dat, dat?.let { entries[it] }?.let(::initCommand))
    }

    /** Null when [dat] is not an init packet. */
    fun initCommand(dat: ByteArray): InitCommand? {
        val command = ProtoPeek.lengthDelimited(dat, 1)
            ?: ProtoPeek.lengthDelimited(dat, 2)?.let { ProtoPeek.lengthDelimited(it, 1) }
            ?: return null
        val init = ProtoPeek.lengthDelimited(command, 2) ?: return null
        val v = ProtoPeek.topLevelVarints(init) ?: return null
        return InitCommand(v[1], v[2], v[4])
    }

    /**
     * The JSON object after `"<key>":`, braces balanced. A real JSON parser is not on this module's classpath and
     * the manifest is flat (string values only), so this is enough for inspection; the DFU library reads the
     * manifest itself when flashing.
     */
    private fun section(json: String, key: String): String? {
        val start = Regex("\"${Regex.escape(key)}\"\\s*:\\s*\\{").find(json) ?: return null
        var depth = 0
        for (i in start.range.last until json.length) {
            when (json[i]) {
                '{' -> depth++
                '}' -> if (--depth == 0) return json.substring(start.range.last, i + 1)
            }
        }
        return null
    }

    private fun value(block: String, key: String): String? =
        Regex("\"${Regex.escape(key)}\"\\s*:\\s*\"([^\"]*)\"").find(block)?.groupValues?.get(1)
}
