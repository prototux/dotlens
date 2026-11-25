package net.prototux.nothingeven.platform.desktop.firmware

import net.prototux.nothingeven.core.data.firmware.FileFirmwarePackages
import net.prototux.nothingeven.core.device.firmware.FirmwareInspector
import net.prototux.nothingeven.core.device.firmware.RingDfuEngine
import net.prototux.nothingeven.device.g2.firmware.EvenPackageInspector
import java.nio.file.Path

/**
 * The desktop's firmware pieces for `FirmwareDeps`: imported packages under `<dataDir>/firmware`, the G2/R1
 * inspector, and no ring DFU. A Nordic Secure DFU client over BlueZ is not built (decision D22), so ring updates
 * need the Android app; glasses updates go through the driver's OTA port like on Android.
 */
class DesktopFirmware(dataDir: Path, log: (String) -> Unit = {}) {
    val packages: FileFirmwarePackages = FileFirmwarePackages(dataDir.resolve(DIR), log = log)
    val inspector: FirmwareInspector = EvenPackageInspector()
    val ringDfu: RingDfuEngine? = null

    companion object {
        const val DIR = "firmware"
    }
}
