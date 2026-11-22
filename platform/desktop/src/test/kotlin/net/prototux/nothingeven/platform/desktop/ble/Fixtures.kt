package net.prototux.nothingeven.platform.desktop.ble

import net.prototux.nothingeven.core.link.BdAddr
import net.prototux.nothingeven.core.link.CharId
import kotlin.uuid.Uuid

/** A right lens as bluetoothd lays it out. UUIDs from evenapp v1 docs/ble-uuids.md. */
internal object G2Tree {
    const val ADAPTER = "/org/bluez/hci0"
    val ADDR = BdAddr.of("02:00:00:B2:CD:50")
    const val DEVICE = "$ADAPTER/dev_02_00_00_B2_CD_50"
    const val SERVICE = "$DEVICE/service0040"
    const val WRITE_PATH = "$SERVICE/char0041"
    const val NOTIFY_PATH = "$SERVICE/char0043"
    const val DISPLAY_PATH = "$SERVICE/char0063"

    val SVC: Uuid = Uuid.parse("00002760-08c2-11e1-9073-0e8ac72e0000")
    val WRITE = CharId(SVC, Uuid.parse("00002760-08c2-11e1-9073-0e8ac72e5401"))
    val NOTIFY = CharId(SVC, Uuid.parse("00002760-08c2-11e1-9073-0e8ac72e5402"))
    val DISPLAY = CharId(SVC, Uuid.parse("00002760-08c2-11e1-9073-0e8ac72e6402"))

    fun adapter(bus: FakeBluezBus, powered: Boolean = true) =
        bus.put(ADAPTER, Bluez.ADAPTER, mapOf("Address" to "00:1A:7D:DA:71:13", "Powered" to powered))

    fun deviceProps(rssi: Short? = -60): Props = buildMap {
        put("Address", ADDR.value)
        put("Name", "Even G2_32_R_ABC")
        put("Connected", false)
        put("ServicesResolved", false)
        if (rssi != null) put("RSSI", rssi)
    }

    fun gatt(bus: FakeBluezBus, mtu: Int? = 247) {
        bus.put(SERVICE, Bluez.GATT_SERVICE, mapOf("UUID" to SVC.toString(), "Device" to DEVICE))
        for ((path, ch) in listOf(WRITE_PATH to WRITE, NOTIFY_PATH to NOTIFY, DISPLAY_PATH to DISPLAY)) {
            bus.put(path, Bluez.GATT_CHAR, buildMap {
                put("UUID", ch.characteristic.toString())
                put("Service", SERVICE)
                if (mtu != null) put("MTU", mtu)
            })
        }
    }

    /** Adapter, known device and resolved GATT database. */
    fun full(mtu: Int? = 247): FakeBluezBus = FakeBluezBus().also {
        adapter(it)
        it.put(DEVICE, Bluez.DEVICE, deviceProps())
        gatt(it, mtu)
    }
}
