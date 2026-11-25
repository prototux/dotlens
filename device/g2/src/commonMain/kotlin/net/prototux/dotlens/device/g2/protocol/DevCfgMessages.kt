package net.prototux.nothingeven.device.g2.protocol

import g2.dev_config_protocol.DevCfgDataPackage
import g2.dev_config_protocol.eDevCfgCommandId
import g2.dev_pair_manager.AuthMgr
import g2.dev_pair_manager.PipeRoleChange
import g2.dev_pair_manager.RingInfo
import g2.dev_pair_manager.eDevice
import g2.dev_pair_manager.eGlassesLR
import g2.dev_settings.BaseConnHeartBeat
import g2.dev_settings.TimeSync
import net.prototux.nothingeven.core.link.BdAddr
import okio.ByteString.Companion.toByteString

/** Connection-level messages on SID 128 (`DevCfgDataPackage`). Every builder takes the one-byte msgId. */
object DevCfgMessages {
    /**
     * AUTHENTICATION `{1:4, 2:id, 3:{1:secAuth=1, 2:phoneType}}`: the first step of the official prelude
     * (`G2_BLE_PROTOCOL.md` §4 step 1; i-soxi bytes in v1 `test_isoxi_auth_bytes`). `secAuth` is true in every
     * captured auth frame; its meaning is unknown.
     */
    fun auth(msgId: Int, phoneType: eDevice = eDevice.PHONE_ANDROID): ByteArray =
        DevCfgDataPackage(
            commandId = eDevCfgCommandId.AUTHENTICATION,
            magicRandom = msgId,
            authMgr = AuthMgr(secAuth = true, phoneType = phoneType),
        ).encode()

    /** PIPE_ROLE_CHANGE: which lens is the command lens. The official app makes the right lens primary. */
    fun pipeRole(msgId: Int, role: eGlassesLR = eGlassesLR.RIGHT): ByteArray =
        DevCfgDataPackage(
            commandId = eDevCfgCommandId.PIPE_ROLE_CHANGE,
            magicRandom = msgId,
            roleChange = PipeRoleChange(asCmdRole = role),
        ).encode()

    /**
     * TIME_SYNC `f128 = {timestamp, timezone}` with the UTC offset in quarter hours (-20 = -5 h,
     * `G2_BLE_PROTOCOL.md` §4 step 3 and §13.7). `timestamp` is uint32: valid until 2106.
     */
    fun timeSync(msgId: Int, epochSeconds: Long, utcOffsetQuarterHours: Int): ByteArray =
        DevCfgDataPackage(
            commandId = eDevCfgCommandId.TIME_SYNC,
            magicRandom = msgId,
            timeSync = TimeSync(timestamp = epochSeconds.toInt(), timezone = utcOffsetQuarterHours),
        ).encode()

    /** BASE_CONNECT_HEART_BEAT `08 0e 10 id 6a 00`: the per-lens 15 s sync keepalive (§9). */
    fun heartbeat(msgId: Int): ByteArray =
        DevCfgDataPackage(
            commandId = eDevCfgCommandId.BASE_CONNECT_HEART_BEAT,
            magicRandom = msgId,
            baseHeartBeat = BaseConnHeartBeat(),
        ).encode()

    /**
     * RING_CONNECT_INFO `{1:6, 2:id, 5:{1:connect, 2:mac}}`: tells the glasses which R1 is theirs; a ring they
     * were never told about does nothing (`RING.md`). The official prelude sends a ring registration on SID
     * 0x91 instead (§4 step 11); which one current firmware needs is unverified on hardware.
     *
     * The MAC goes little-endian, as in every capture of a ring MAC from the glasses: the ring C2:00:00:C3:F0:B8
     * (`PROTOCOL_NOTES.md` connection table) appears as `b8 f0 c3 00 00 c2` in `91-00` (§`0x91-00`) and in the
     * official `91-20` (`G2_BLE_PROTOCOL.md` §4 step 11). v1 sent display order here; byte order for this message
     * is unverified on hardware.
     */
    fun ringConnectInfo(msgId: Int, ring: BdAddr, connect: Boolean = true): ByteArray =
        DevCfgDataPackage(
            commandId = eDevCfgCommandId.RING_CONNECT_INFO,
            magicRandom = msgId,
            ringInfo = RingInfo(connectRing = connect, ringMac = ring.bytes().reversedArray().toByteString()),
        ).encode()
}

internal fun BdAddr.bytes(): ByteArray = toString().split(':').map { it.toInt(16).toByte() }.toByteArray()
