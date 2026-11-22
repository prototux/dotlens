#!/usr/bin/env python3
"""Seed the golden vectors from evenapp v1 (same author, MIT) and v1 docs/PROTOCOL_NATIVE.md §2.5.

Every hex literal in v1 python/tests/{test_protocol,test_native,test_ring_frame}.py becomes a vector; where
a test only checks a prefix/suffix or a property (time sync, ring frame, file START), the full bytes are
computed with v1's own code and the vector says so in "source". Run once per v1 change:

    python3 testdata/vectors/extract_v1.py /path/to/evenapp-v1/evenapp
    python3 testdata/vectors/gen_kotlin.py

reencode: "exact"    our encoder must reproduce the bytes;
          "semantic" the bytes write proto3 defaults explicitly (v1/MentraOS builders), which Wire omits:
                     our encoding must decode to the same message;
          "decode"   no encoder in :device:g2 yet, or the bytes are not what we send: decoding only.
schema_mismatch: the bytes disagree with a wire type in proto/g2 (2.4.1 types), so the decoder must refuse them.
"""
import json
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
T_PROTO = "evenapp-v1 python/tests/test_protocol.py"
T_NATIVE = "evenapp-v1 python/tests/test_native.py"
T_RING = "evenapp-v1 python/tests/test_ring_frame.py"
DOC = "evenapp-v1 docs/PROTOCOL_NATIVE.md §2.5"


def payload(name, source, hex_, sid, command, msg_id, reencode, fields, schema_mismatch=False, lens="R"):
    d = {"kind": "payload", "sid": sid, "command": command, "msg_id": msg_id, "reencode": reencode, "fields": fields}
    if schema_mismatch:
        d["schema_mismatch"] = True
    return {"name": name, "source": source, "dir": "tx", "lens": lens, "hex": hex_, "decoded": d}


def aa(name, source, hex_, dir_, lens, reencode, message, frame_mod, schema_mismatch=False):
    b = bytes.fromhex(hex_)
    pkt = frame_mod.Reassembler().feed(b)
    assert pkt is not None and pkt.crc_ok, name
    d = {"kind": "aa", "type": b[1], "seq": b[2], "sid": b[6], "flags": b[7], "packets": b[4],
         "payload": pkt.payload.hex(), "reencode": reencode, "message": message}
    if schema_mismatch:
        d["schema_mismatch"] = True
    return {"name": name, "source": source, "dir": dir_, "lens": lens, "hex": hex_, "decoded": d}


def main(v1: Path):
    sys.path.insert(0, str(v1 / "python"))
    from eveng2.protocol import frame, native, ring_frame as rf, system  # noqa: E402

    checksums = [
        {"name": "crc16_ccitt.keepalive", "source": f"{T_PROTO}::test_crc_matches_doc_keepalive", "dir": "none",
         "lens": None, "hex": "080c104f7200", "decoded": {"kind": "crc", "algorithm": "crc16_ccitt", "value": 0xCC79}},
        {"name": "crc32c.check", "source": f"{T_RING}::test_crc32c_is_the_canonical_one", "dir": "none",
         "lens": None, "hex": b"123456789".hex(), "decoded": {"kind": "crc", "algorithm": "crc32c", "value": 0xE3069283}},
        {"name": "crc16_modbus.check", "source": f"{T_RING}::test_crc16_modbus_check_value", "dir": "none",
         "lens": None, "hex": b"123456789".hex(), "decoded": {"kind": "crc", "algorithm": "crc16_modbus", "value": 0x4B37}},
        {"name": "crc32c_msb.check", "source": f"{T_PROTO}::test_v2_file_service (value computed with v1 native.crc32c_msb)",
         "dir": "none", "lens": None, "hex": b"123456789".hex(),
         "decoded": {"kind": "crc", "algorithm": "crc32c_msb", "value": native.crc32c_msb(b"123456789")}},
        {"name": "varint.minus20", "source": f"{T_PROTO}::test_varint_negative", "dir": "none", "lens": None,
         "hex": "ecffffffffffffffff01", "decoded": {"kind": "varint", "value": -20}},
    ]

    ts = system.time_sync(0x0F, epoch=1700000000, tz_quarters=-24).hex()
    assert ts.startswith("088001100f820811") and ts.endswith("10e8ffffffffffffffff01")
    payloads = [
        payload("dev_config.auth", f"{T_PROTO}::test_isoxi_auth_bytes", "0804100c1a0408011004", 128, 4, 0x0C, "exact",
                "AUTHENTICATION authMgr{secAuth=true, phoneType=4 ANDROID}"),
        payload("dev_config.pipe_role.left", f"{T_PROTO}::test_isoxi_auth_bytes (capability_response)",
                "0805100e22020802", 128, 5, 0x0E, "exact", "PIPE_ROLE_CHANGE roleChange{asCmdRole=2 LEFT}"),
        payload("dev_config.pipe_role.right", f"{T_PROTO}::test_v2_setting_and_init_messages", "0805100e22020801",
                128, 5, 0x0E, "exact", "PIPE_ROLE_CHANGE roleChange{asCmdRole=1 RIGHT}"),
        payload("dev_config.time_sync", f"{T_PROTO}::test_isoxi_auth_bytes (full bytes from v1 system.time_sync)", ts,
                128, 128, 0x0F, "exact", "TIME_SYNC timeSync{timestamp=1700000000, timezone=-24 quarter hours}"),
        payload("dev_config.heartbeat", f"{T_PROTO}::test_isoxi_auth_bytes", "080e10106a00", 128, 14, 0x10, "exact",
                "BASE_CONNECT_HEART_BEAT baseHeartBeat{}"),
        payload("dev_config.ring_connect_info", f"{T_PROTO}::test_ring_connect_info", "080610182a0a08011206c20000c3f0b8",
                128, 6, 0x18, "exact", "RING_CONNECT_INFO ringInfo{connectRing=true, ringMac=C2:00:00:C3:F0:B8}"),
        payload("g2_setting.brightness", f"{T_PROTO}::test_v2_setting_and_init_messages", "080110031a060a040801102a",
                9, 1, 3, "decode",
                "DeviceReceiveInfo brightness{autoAdjust=1, level=42}: two members of a 2.4.1 oneof, so a decoder "
                "keeps level=42 only; we send one member per message"),
        payload("g2_setting.head_up_off", f"{T_PROTO}::test_v2_setting_and_init_messages", "080110011a0422020800",
                9, 1, 1, "exact", "DeviceReceiveInfo headUp{switch=0 (a oneof member, so written explicitly)}"),
        payload("g2_setting.head_up_angle", f"{T_PROTO}::test_v2_setting_and_init_messages", "080110011a042202101e",
                9, 1, 1, "exact", "DeviceReceiveInfo headUp{angle=30}"),
        payload("g2_setting.hud_height", f"{T_PROTO}::test_v2_setting_and_init_messages", "080110011a041202080c",
                9, 1, 1, "exact", "DeviceReceiveInfo yCoordinate{level=12 (99 clamped)}"),
        payload("g2_setting.basic_info_request", f"{T_PROTO}::test_v2_setting_and_init_messages", "0802100522020801",
                9, 2, 5, "exact", "DeviceReceiveRequest{settingInfoType=APP_REQUIRE_BASIC_SETTING}"),
        payload("onboarding.finish", f"{T_PROTO}::test_v2_setting_and_init_messages", "080110071a020804",
                16, 1, 7, "exact", "CONFIG config{processId=FINISH}"),
        payload("sync_info.request", f"{T_PROTO}::test_v2_setting_and_init_messages (gesture_ctrl_init)", "08001009",
                13, 0, 9, "semantic", "APP_REQUEST_SYNC_INFO (command 0 written explicitly)"),
        payload("even_ai.config.off", f"{T_PROTO}::test_v2_dashboard_and_ai", "080a10056a06080010202000",
                7, 10, 5, "decode", "CONFIG config{voiceSwitch=0, streamSpeed=32, duplexMode=0}"),
        payload("even_ai.config.on", f"{T_PROTO}::test_v2_dashboard_and_ai", "080a10056a06080110202001",
                7, 10, 5, "decode", "CONFIG config{voiceSwitch=1, streamSpeed=32, duplexMode=1}"),
        payload("even_ai.ctrl.enter", f"{T_PROTO}::test_v2_dashboard_and_ai", "080110061a020802",
                7, 1, 6, "decode", "CTRL ctrl{status=EVEN_AI_ENTER}"),
        payload("even_ai.heartbeat", f"{T_NATIVE}::test_native_message_layouts", "080910465a020801",
                7, 9, 0x46, "decode", "HEARTBEAT heartbeat{hbCnt=1}"),
        payload("even_ai.analyse", f"{T_NATIVE}::test_native_message_layouts", "080410433200",
                7, 4, 0x43, "decode", "ANALYSE analyseInfo{}"),
        payload("evenhub.audio_on", f"{T_PROTO}::test_v2_evenhub_audio_and_menu_event", "080f10079201020801",
                224, 15, 7, "decode", "APP_REQUEST_AUDIO_CTR_PACKET AudioCtrCommand{AudoFuncEn=1}"),
        payload("evenhub.keepalive", f"{T_NATIVE}::test_native_app_builders", "080c104f7200",
                224, 12, 0x4F, "exact", "APP_REQUEST_HEARTBEAT_PACKET HeartPacketCmd{}"),
        payload("dashboard.clear_all", f"{T_NATIVE}::test_native_message_layouts", "080d104a7a020801",
                1, 13, 0x4A, "exact", "APP_REQUEST_CLEAR_ALL_DATA ResClearAllData{cmd=1}"),
    ]

    frames = [
        aa("evenhub.keepalive", f"{T_PROTO}::test_single_frame_layout", "aa2105080101e020080c104f720079cc",
           "tx", "R", "exact", "EvenHub keepalive, msgId 0x4f", frame),
        aa("g2_setting.device_info", f"{T_PROTO}::test_real_devinfo_packet",
           "aa12532b01010901080210022223080110231806"
           "2a08322e302e372e3136" "3208322e302e372e3136" "401e500160649001019d86",
           "rx", "R", "decode", "device info notify: battery 100, firmware 2.0.7.16 / 2.0.7.16, head-up angle 30", frame),
        aa("dashboard.clear_all", DOC, "aa21010a01010120080d104a7a0208019a55", "tx", "R", "exact",
           "CLEAR_ALL_DATA, msgId 0x4a", frame),
        aa("dashboard.schedule_clear", DOC + " (VERIFIED on hardware)",
           "aa210116010101200802104b220e08011a0a12081a060800100020018bc4",
           "tx", "R", "semantic", "schedule clear: total=0, num=0 written explicitly, authority=1", frame),
        aa("dashboard.weather", DOC + " (schema-exact, untested)",
           "aa210123010101200802104c221b08021a170a150a130900000000008035401001180120d08bcab706b5fd",
           "tx", "R", "decode", "weather 21.5 C (double; v1 found the firmware wants float, as 2.4.1 types it), sunny",
           frame, schema_mismatch=True),
        aa("dashboard.stock", DOC + " (schema-exact, untested)",
           "aa210161010101200802104d225908031a5512531251080110001a4b0a04"
           "4141504c1202555321ae47e17a14aef33f290000000000706c4032054170"
           "706c6568017003796666666666166c408201180000000000206c403333333333436c400000000000706c402511",
           "tx", "R", "decode", "stock AAPL 1 of 1 (prices as double; the firmware wants float, PROTOCOL_NATIVE.md §2.5)",
           frame, schema_mismatch=True),
        aa("dashboard.news", DOC + " (schema-exact, untested)",
           "aa21013c010101200802104e223408041a30122e0a2c080110001a2608011208486561646c696e6518d08bcab706"
           "2207526575746572732a09426f64792074657874f3cc",
           "tx", "R", "decode", "news widget 1 of 1: Headline / Reuters / Body text", frame),
        aa("dashboard.app_receive", DOC, "aa21010c01010120080410502a0408011000326b", "tx", "R", "semantic",
           "APP_RECEIVE answering glasses cmd 3 with their magic 0x50; flag=0 written explicitly", frame),
    ]

    ring = rf.build(rf.MODULE_SYSTEM, rf.CMD_DEVICE_STATUS, seq=0x1234)
    head = rf.parse(ring)
    assert head and head["crc_ok"]
    fragments = rf.fragment(ring, chunk=7)
    ring_vectors = [
        {"name": "ring.device_status", "source": f"{T_RING}::test_frame_roundtrip_and_batch_reassembly (bytes from v1 rf.build)",
         "dir": "tx", "lens": None, "hex": ring.hex(),
         "decoded": {"kind": "ring_frame", "module": 1, "command": 1, "sub": 0, "status": 0, "seq": 0x1234}},
        {"name": "ring.device_status.fragments", "source": f"{T_RING}::test_frame_roundtrip_and_batch_reassembly (v1 rf.fragment, chunk 7)",
         "dir": "tx", "lens": None, "hex": ring.hex(),
         "decoded": {"kind": "ring_fragments", "chunk": 7, "fragments": [f.hex() for f in fragments]}},
        {"name": "file.start.check", "source": f"{T_PROTO}::test_v2_file_service (layout; bytes from v1 native.file_start)",
         "dir": "tx", "lens": "R", "hex": native.file_start(1, b"123456789").hex(),
         "decoded": {"kind": "file_start", "file_type": 1, "content": b"123456789".hex(), "file_name": native.NOTIFY_PATH}},
    ]

    for fname, vectors in (("checksums.json", checksums), ("payloads.json", payloads),
                           ("aa_frames.json", frames), ("ring_and_file.json", ring_vectors)):
        (HERE / fname).write_text(json.dumps(vectors, indent=2) + "\n")
        print(f"{fname}: {len(vectors)} vectors")


if __name__ == "__main__":
    main(Path(sys.argv[1]) if len(sys.argv) > 1 else HERE.parents[2] / "evenapp-v1" / "evenapp")
