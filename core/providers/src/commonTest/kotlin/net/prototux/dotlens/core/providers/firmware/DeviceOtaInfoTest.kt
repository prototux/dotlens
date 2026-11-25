package net.prototux.nothingeven.core.providers.firmware

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DeviceOtaInfoTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun parsesAnEnvelopeAndModeInteger() {
        val body = """
            {"code":200,"msg":"ok","data":{
              "id":42,"version":"1.6.5","fileId":7,"fileSize":1048576,
              "fileSign":"d41d8cd98f00b204e9800998ecf8427e","subPath":"/fw/g2/1.6.5.bin",
              "mode":2,"name":"G2","region":"GLOBAL"}}
        """.trimIndent()
        val envelope = json.decodeFromString(
            EvenApiEnvelope.serializer(DeviceOtaInfo.serializer()),
            body,
        )
        assertTrue(envelope.isSuccess)
        val info = envelope.data!!
        assertEquals("1.6.5", info.version)
        assertEquals(1048576L, info.fileSize)
        assertEquals(FirmwareUpdateMode.Silent, info.mode)
        assertTrue(info.hasDownloadableFirmware)
    }

    @Test
    fun modeMapsOptionalSilentForce() {
        assertEquals(FirmwareUpdateMode.Optional, FirmwareUpdateMode.fromWire(1))
        assertEquals(FirmwareUpdateMode.Silent, FirmwareUpdateMode.fromWire(2))
        assertEquals(FirmwareUpdateMode.Force, FirmwareUpdateMode.fromWire(3))
        assertEquals(null, FirmwareUpdateMode.fromWire(99))
    }

    @Test
    fun noSubPathMeansNothingToDownload() {
        val info = DeviceOtaInfo(version = "1.0.0", subPath = "")
        assertFalse(info.hasDownloadableFirmware)
        assertFalse(DeviceOtaInfo(version = "", subPath = "/fw/x.bin").hasDownloadableFirmware)
    }

    @Test
    fun unknownBusinessCodeIsNotSuccess() {
        val body = """{"code":400,"msg":"paramError","data":null}"""
        val env = json.decodeFromString(EvenApiEnvelope.serializer(DeviceOtaInfo.serializer()), body)
        assertFalse(env.isSuccess)
        assertEquals(400, env.code)
    }
}
