package net.prototux.nothingeven.platform.desktop.ble

import net.prototux.nothingeven.core.link.WriteMode
import net.prototux.nothingeven.core.link.WriteStatus
import org.bluez.exceptions.BluezInvalidValueLengthException
import org.bluez.exceptions.BluezNotConnectedException
import org.freedesktop.dbus.errors.UnknownObject
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class BluezMappingTest {
    @Test
    fun writeErrorsMapToStatuses() {
        val st = { name: String, detail: String -> writeStatusOf(BluezError(name, detail), size = 300, max = 244) }
        assertEquals(WriteStatus.TooLong(300, 244), st(Bluez.ERR_INVALID_LENGTH, "Invalid Length"))
        assertEquals(WriteStatus.NotConnected, st(Bluez.ERR_NOT_CONNECTED, ""))
        assertEquals(WriteStatus.NotConnected, st(Bluez.ERR_UNKNOWN_OBJECT, "Method WriteValue doesn't exist"))
        assertEquals(WriteStatus.NotConnected, st(Bluez.ERR_FAILED, "Not connected"))
        val failed = st(Bluez.ERR_FAILED, "Operation failed with ATT error: 0x0e")
        assertIs<WriteStatus.Failed>(failed)
        assertNull(failed.code)
        assertEquals("org.bluez.Error.Failed: Operation failed with ATT error: 0x0e", failed.detail)
        assertIs<WriteStatus.Failed>(st(Bluez.ERR_IN_PROGRESS, "In Progress"))
    }

    @Test
    fun writeLimitsFollowTheMtu() {
        assertEquals(244, maxWriteLength(247, WriteMode.WithoutResponse))
        assertEquals(20, maxWriteLength(ATT_DEFAULT_MTU, WriteMode.WithoutResponse))
        assertEquals(ATT_MAX_VALUE, maxWriteLength(247, WriteMode.WithResponse))
    }

    @Test
    fun exceptionClassesMapToDbusErrorNames() {
        assertEquals("org.bluez.Error.NotConnected", dbusErrorName(BluezNotConnectedException("x")))
        assertEquals("org.bluez.Error.InvalidValueLength", dbusErrorName(BluezInvalidValueLengthException("x")))
        assertEquals("org.freedesktop.DBus.Error.UnknownObject", dbusErrorName(UnknownObject("x")))
        assertEquals("java.lang.IllegalStateException", dbusErrorName(IllegalStateException()))
    }

    @Test
    fun gattTableResolvesByServiceAndCharacteristicUuid() {
        val bus = G2Tree.full()
        // A characteristic of another device and one with a dangling service must not leak in.
        bus.put("/org/bluez/hci0/dev_00_00_00_00_00_01/service0010/char0011", Bluez.GATT_CHAR,
            mapOf("UUID" to G2Tree.WRITE.characteristic.toString(), "Service" to "/org/bluez/hci0/dev_00_00_00_00_00_01/service0010"))
        bus.put("${G2Tree.DEVICE}/service0090/char0091", Bluez.GATT_CHAR,
            mapOf("UUID" to "00002a00-0000-1000-8000-00805f9b34fb", "Service" to "${G2Tree.DEVICE}/service0090"))
        val table = gattTable(bus.managedObjects(), G2Tree.DEVICE)
        assertEquals(
            mapOf(G2Tree.WRITE to G2Tree.WRITE_PATH, G2Tree.NOTIFY to G2Tree.NOTIFY_PATH, G2Tree.DISPLAY to G2Tree.DISPLAY_PATH),
            table,
        )
    }

    @Test
    fun devicePathIsFoundByAddressUnderTheAdapter() {
        val tree = G2Tree.full().managedObjects()
        assertEquals(G2Tree.DEVICE, tree.devicePath(G2Tree.ADAPTER, G2Tree.ADDR))
        assertNull(tree.devicePath("/org/bluez/hci1", G2Tree.ADDR))
    }

    @Test
    fun propsAcceptTheShapesDbusJavaProduces() {
        val p: Props = mapOf("Value" to listOf<Byte>(1, 2), "UUIDs" to arrayOf("a", "b"), "RSSI" to (-60).toShort())
        assertContentEquals(byteArrayOf(1, 2), p.bytes("Value"))
        assertEquals(listOf("a", "b"), p.strings("UUIDs"))
        assertEquals(-60, p.int("RSSI"))
        assertNull(advertOf(mapOf("Address" to "not an address", "RSSI" to (-1).toShort())))
    }
}
