package net.prototux.nothingeven.core.link

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.uuid.Uuid

class ReadSeamTest {
    private val battery = CharId(Uuid.parse("0000180f-0000-1000-8000-00805f9b34fb"), Uuid.parse("00002a19-0000-1000-8000-00805f9b34fb"))

    /** A link that implements nothing but what the interface requires. */
    private open class BareLink : GattLink {
        override val addr = BdAddr.of("02:00:00:B2:CD:51")
        override val events: Flow<GattEvent> = emptyFlow()
        override suspend fun connect(opts: ConnectOpts): ConnectResult = ConnectResult.Connected(23)
        override suspend fun write(ch: CharId, data: ByteArray, mode: WriteMode): WriteStatus = WriteStatus.Ok
        override suspend fun requestMtu(mtu: Int): Int = mtu
        override fun tune(priority: ConnPriority, phy: PhyPref): TuneStatus = TuneStatus.Unsupported
        override suspend fun disconnect() = Unit
    }

    @Test
    fun aLinkWithoutReadsFailsEveryReadInsteadOfThrowing() = runTest {
        val r = BareLink().read(battery)
        assertIs<WriteStatus.Failed>(assertIs<ReadResult.Failed>(r).status)
        assertNull(BareLink().readOrNull(battery))
    }

    @Test
    fun readOrNullGivesTheValueOnly() = runTest {
        val link = object : BareLink() {
            override suspend fun read(ch: CharId): ReadResult =
                if (ch == battery) ReadResult.Value(byteArrayOf(87)) else ReadResult.Failed(WriteStatus.UnknownCharacteristic(ch))
        }
        assertContentEquals(byteArrayOf(87), link.readOrNull(battery))
        assertNull(link.readOrNull(battery.copy(characteristic = Uuid.parse("00002a24-0000-1000-8000-00805f9b34fb"))))
    }

    @Test
    fun valuesCompareByContent() {
        assertEquals(ReadResult.Value(byteArrayOf(1, 2)), ReadResult.Value(byteArrayOf(1, 2)))
        assertNotEquals(ReadResult.Value(byteArrayOf(1, 2)), ReadResult.Value(byteArrayOf(1)))
    }
}
