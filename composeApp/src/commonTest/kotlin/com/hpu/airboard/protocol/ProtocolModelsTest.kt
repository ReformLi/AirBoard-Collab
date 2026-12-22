package com.hpu.airboard.protocol

import com.hpu.airboard.core.AppConfig
import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ProtocolModelsTest {

    @Test
    fun helloDecodesWithDefaultsAndIgnoresUnknownFields() {
        val decoded = decodeMessage<ClientMessage>(
            """{"type":"hello","code":"002468","futureField":true}""",
        )
        val hello = assertIs<HelloMessage>(decoded)
        assertEquals(1, hello.protocolVersion)
        assertEquals("002468", hello.code)
        assertEquals(null, hello.clientId)
        assertEquals(null, hello.name)
    }

    @Test
    fun clientMessagesEncodeTypeDiscriminatorAndLowercaseEnums() {
        val startJson = encodeMessage(
            DrawStartMessage(
                strokeId = "c-7f3a91d2-1-a1b2c3",
                tool = Tool.PEN,
                lineWidth = 4,
                point = Point(0.12f, 0.34f),
            ),
        )
        val obj = Json.parseToJsonElement(startJson).jsonObject
        assertEquals("draw_start", obj["type"]?.jsonPrimitive?.content)
        assertEquals("pen", obj["tool"]?.jsonPrimitive?.content)

        val clearJson = encodeMessage<ClientMessage>(ClearAllMessage)
        assertEquals("""{"type":"clear_all"}""", clearJson)

        val undoJson = encodeMessage<ClientMessage>(UndoMessage())
        assertEquals("""{"type":"undo"}""", undoJson)

        val arrowJson = encodeMessage(
            DrawStartMessage("stroke-0001", Tool.ARROW, 8, Point(0.5f, 0.5f)),
        )
        assertTrue(arrowJson.contains(""""tool":"arrow""""))
        assertTrue(arrowJson.contains(""""lineWidth":8"""))
    }

    @Test
    fun serverMessagesDecodeFromProtocolExamples() {
        val snapshot = assertIs<ServerMessage>(
            decodeMessage<ServerMessage>(
                """
                {
                  "type":"state_snapshot","protocolVersion":1,"sessionId":"s-3f9c2a71",
                  "clientId":"c-7f3a91d2","revision":12,"allowAnnotation":true,
                  "hostName":"AirBoard-Pixel",
                  "clients":[{"clientId":"c-7f3a91d2","name":"Chrome"}],
                  "strokes":[
                    {"strokeId":"c-51ab09e4-1-9e7d01","clientId":"c-51ab09e4","tool":"rect",
                     "lineWidth":4,"points":[{"x":0.2,"y":0.3},{"x":0.6,"y":0.7}],"finished":true},
                    {"strokeId":"c-7f3a91d2-1-a1b2c3","clientId":"c-7f3a91d2","tool":"pen",
                     "lineWidth":2,"points":[{"x":0.1,"y":0.1},{"x":0.12,"y":0.14}],"finished":false}
                  ]
                }
                """.trimIndent(),
            ),
        )
        assertIs<StateSnapshotMessage>(snapshot)
        assertEquals("c-7f3a91d2", snapshot.clientId)
        assertEquals(2, snapshot.strokes.size)
        assertTrue(snapshot.strokes[0].finished)
        assertFalse(snapshot.strokes[1].finished)
        assertEquals("c-7f3a91d2", snapshot.strokes[1].clientId)

        val relayStart = assertIs<DrawRelayMessage>(
            decodeMessage<ServerMessage>(
                """{"type":"draw_relay","event":"start","strokeId":"c-7f3a91d2-1-a1b2c3","clientId":"c-7f3a91d2","tool":"pen","lineWidth":4,"point":{"x":0.12,"y":0.34},"revision":13}""",
            ),
        )
        assertEquals(DrawEvent.START, relayStart.event)
        assertEquals(Tool.PEN, relayStart.tool)
        assertEquals(4, relayStart.lineWidth)

        val relayMove = assertIs<DrawRelayMessage>(
            decodeMessage<ServerMessage>(
                """{"type":"draw_relay","event":"move","strokeId":"c-7f3a91d2-1-a1b2c3","clientId":"c-7f3a91d2","point":{"x":0.15,"y":0.36},"revision":14}""",
            ),
        )
        assertEquals(DrawEvent.MOVE, relayMove.event)
        assertEquals(null, relayMove.tool)
        assertEquals(null, relayMove.lineWidth)

        val undoNoop = assertIs<UndoAckMessage>(
            decodeMessage<ServerMessage>(
                """{"type":"undo_ack","clientId":"c-7f3a91d2","revision":16}""",
            ),
        )
        assertEquals(null, undoNoop.removedStrokeId)

        val undoApplied = assertIs<UndoAckMessage>(
            decodeMessage<ServerMessage>(
                """{"type":"undo_ack","removedStrokeId":"c-7f3a91d2-1-a1b2c3","clientId":"c-7f3a91d2","revision":16}""",
            ),
        )
        assertEquals("c-7f3a91d2-1-a1b2c3", undoApplied.removedStrokeId)

        val clearAck = assertIs<ClearAckMessage>(
            decodeMessage<ServerMessage>("""{"type":"clear_ack","by":"c-7f3a91d2","revision":17}"""),
        )
        assertEquals("c-7f3a91d2", clearAck.by)

        val permission = assertIs<PermissionUpdateMessage>(
            decodeMessage<ServerMessage>(
                """{"type":"permission_update","allowAnnotation":false,"revision":18}""",
            ),
        )
        assertFalse(permission.allowAnnotation)

        val error = assertIs<ErrorMessage>(
            decodeMessage<ServerMessage>(
                """{"type":"error","code":"ANNOTATION_DISABLED","message":"发起端已暂停浏览器标注"}""",
            ),
        )
        assertEquals(ErrorCode.ANNOTATION_DISABLED, error.code)
        assertEquals(null, error.revision)
    }

    @Test
    fun permissionUpdateAnnotationsVisibleIsOptionalAndDefaultTrue() {
        // 老服务端 / 未携带字段：缺省按 true（可见）处理，行为与旧协议一致
        val legacy = assertIs<PermissionUpdateMessage>(
            decodeMessage<ServerMessage>(
                """{"type":"permission_update","allowAnnotation":false,"revision":18}""",
            ),
        )
        assertFalse(legacy.allowAnnotation)
        assertTrue(legacy.annotationsVisible)

        // 默认 true：序列化省略字段（encodeDefaults = false），向后兼容
        val visibleJson = encodeMessage<ServerMessage>(
            PermissionUpdateMessage(allowAnnotation = false, revision = 19),
        )
        assertFalse(visibleJson.contains("""annotationsVisible"""), visibleJson)
        assertTrue(visibleJson.contains(""""allowAnnotation":false"""), visibleJson)

        // 隐藏批注层：显式输出 annotationsVisible=false，并可往返
        val hidden = PermissionUpdateMessage(allowAnnotation = false, annotationsVisible = false, revision = 20)
        val hiddenJson = encodeMessage<ServerMessage>(hidden)
        assertTrue(hiddenJson.contains(""""annotationsVisible":false"""), hiddenJson)
        assertTrue(hiddenJson.contains(""""allowAnnotation":false"""), hiddenJson)
        val decoded = assertIs<PermissionUpdateMessage>(decodeMessage<ServerMessage>(hiddenJson))
        assertFalse(decoded.allowAnnotation)
        assertFalse(decoded.annotationsVisible)
        assertEquals(hidden, decoded)

        // 旧客户端视角：未知字段被忽略（只读已知字段），不抛异常
        val withExtra = decodeMessage<ServerMessage>(
            """{"type":"permission_update","allowAnnotation":true,"annotationsVisible":false,"futureField":123,"revision":21}""",
        )
        val extra = assertIs<PermissionUpdateMessage>(withExtra)
        assertTrue(extra.allowAnnotation)
        assertFalse(extra.annotationsVisible)
    }

    @Test
    fun snapshotAlwaysEncodesFinishedFlag() {
        val snapshot = StateSnapshotMessage(
            protocolVersion = 1,
            sessionId = "s-3f9c2a71",
            clientId = "c-7f3a91d2",
            revision = 12,
            allowAnnotation = true,
            hostName = "AirBoard-Pixel",
            clients = listOf(ClientInfo("c-7f3a91d2", "Chrome")),
            strokes = listOf(
                Stroke("stroke-0001", "c-7f3a91d2", Tool.PEN, 4, listOf(Point(0.1f, 0.2f)), true),
                Stroke("stroke-0002", "c-7f3a91d2", Tool.RECT, 8, listOf(Point(0.1f, 0.2f)), false),
            ),
        )
        val json = encodeMessage<ServerMessage>(snapshot)
        val obj = Json.parseToJsonElement(json).jsonObject
        assertEquals("state_snapshot", obj["type"]?.jsonPrimitive?.content)
        assertTrue(json.contains(""""finished":true"""))
        assertTrue(json.contains(""""finished":false"""))
        val strokes = Json.parseToJsonElement(json).jsonObject["strokes"]!!
        assertTrue(strokes.toString().contains(""""finished":false"""))

        val roundTrip = decodeMessage<ServerMessage>(json)
        assertEquals(snapshot, roundTrip)
    }

    @Test
    fun strokeColorDefaultsToAccentAndSerializesWhenNonDefault() {
        // 老客户端/快照缺省 color：解码为默认可 accent
        val legacy = assertIs<StateSnapshotMessage>(
            decodeMessage<ServerMessage>(
                """
                {
                  "type":"state_snapshot","protocolVersion":1,"sessionId":"s-3f9c2a71",
                  "clientId":"c-7f3a91d2","revision":1,"allowAnnotation":true,"hostName":"AirBoard-Pixel",
                  "clients":[],
                  "strokes":[
                    {"strokeId":"stroke-0001","clientId":"c-7f3a91d2","tool":"pen","lineWidth":4,
                     "points":[{"x":0.1,"y":0.2}],"finished":true}
                  ]
                }
                """.trimIndent(),
            ),
        )
        assertEquals(AppConfig.STROKE_COLOR_DEFAULT, legacy.strokes.single().color)

        // 非默认颜色编码显式输出并可往返
        val colored = Stroke(
            strokeId = "stroke-0002",
            clientId = "c-7f3a91d2",
            tool = Tool.PEN,
            lineWidth = 4,
            points = listOf(Point(0.1f, 0.2f)),
            finished = true,
            color = "#007AFF",
        )
        val snapshot = StateSnapshotMessage(
            protocolVersion = 1,
            sessionId = "s-3f9c2a71",
            clientId = "c-7f3a91d2",
            revision = 2,
            allowAnnotation = true,
            hostName = "AirBoard-Pixel",
            clients = emptyList(),
            strokes = listOf(colored),
        )
        val json = encodeMessage<ServerMessage>(snapshot)
        assertTrue(json.contains(""""color":"#007AFF""""), json)
        val roundTrip = assertIs<StateSnapshotMessage>(decodeMessage<ServerMessage>(json))
        assertEquals(colored, roundTrip.strokes.single())
        assertEquals("#007AFF", roundTrip.strokes.single().color)

        // 默认 accent 等于默认值，编码时省略（解码端按缺省回退 accent）
        val defaultJson = encodeMessage<ServerMessage>(
            snapshot.copy(strokes = listOf(colored.copy(color = AppConfig.STROKE_COLOR_DEFAULT))),
        )
        assertFalse(defaultJson.contains(""""color""""), defaultJson)
    }

    @Test
    fun drawStartColorIsOptionalAndDrawRelayCarriesStartColor() {
        val withoutColor = encodeMessage<ClientMessage>(
            DrawStartMessage("stroke-0001", Tool.PEN, 4, Point(0.1f, 0.2f)),
        )
        assertFalse(withoutColor.contains(""""color""""), withoutColor)

        val withColor = encodeMessage<ClientMessage>(
            DrawStartMessage("stroke-0001", Tool.PEN, 4, Point(0.1f, 0.2f), color = "#007aff"),
        )
        val decoded = assertIs<DrawStartMessage>(decodeMessage<ClientMessage>(withColor))
        assertEquals("#007aff", decoded.color)

        val relay = assertIs<DrawRelayMessage>(
            decodeMessage<ServerMessage>(
                """{"type":"draw_relay","event":"start","strokeId":"c-7f3a91d2-1-a1b2c3","clientId":"c-7f3a91d2","tool":"pen","lineWidth":4,"color":"#007AFF","point":{"x":0.12,"y":0.34},"revision":13}""",
            ),
        )
        assertEquals("#007AFF", relay.color)

        val relayWithoutColor = assertIs<DrawRelayMessage>(
            decodeMessage<ServerMessage>(
                """{"type":"draw_relay","event":"move","strokeId":"c-7f3a91d2-1-a1b2c3","clientId":"c-7f3a91d2","point":{"x":0.15,"y":0.36},"revision":14}""",
            ),
        )
        assertEquals(null, relayWithoutColor.color)
    }

    @Test
    fun unknownMessageTypeIsRejected() {
        assertFailsWith<SerializationException> {
            decodeMessage<ProtocolMessage>("""{"type":"teleport","strokeId":"stroke-0001"}""")
        }
        // 缺少必填字段（draw_move.strokeId）必须拒绝
        assertFailsWith<SerializationException> {
            decodeMessage<ProtocolMessage>("""{"type":"draw_move","point":{"x":0.1,"y":0.1}}""")
        }
        // 但 {"type":"undo"} 是合法的：targetStrokeId 可省略，表示撤销最近一条
        assertIs<UndoMessage>(decodeMessage<ProtocolMessage>("""{"type":"undo"}"""))
    }

    @Test
    fun serverMessageTypeCannotBeDecodedAsClientMessage() {
        assertFailsWith<SerializationException> {
            decodeMessage<ClientMessage>("""{"type":"clear_ack","by":"c-7f3a91d2","revision":1}""")
        }
    }

    @Test
    fun statusJsonEncodesAllFieldsAndHasNoPairingCode() {
        val status = ServerStatus(
            running = true,
            sharing = true,
            frameAvailable = true,
            frameSeq = 42,
            frameWidth = 960,
            frameHeight = 540,
            clients = 2,
            allowAnnotation = true,
            port = 8080,
            addresses = listOf("192.168.1.23"),
            uptimeMs = 125000,
        )
        val json = StatusJson.encodeToString(status)
        val obj = Json.parseToJsonElement(json).jsonObject
        assertEquals("AirBoard", obj["app"]?.jsonPrimitive?.content)
        assertEquals(1, obj["protocolVersion"]?.jsonPrimitive?.content?.toInt())
        assertEquals(42, obj["frameSeq"]?.jsonPrimitive?.content?.toLong())
        assertTrue(obj.containsKey("frameAvailable"))
        assertTrue(obj.containsKey("allowAnnotation"))
        assertFalse(obj.containsKey("pairingCode"))
        assertEquals(status, StatusJson.decodeFromString<ServerStatus>(json))
    }

    @Test
    fun pointClampingRejectsNonFiniteValues() {
        assertEquals(Point(1f, 0f), Point(1.5f, -0.2f).clampedOrNull())
        assertEquals(Point(0.25f, 0.75f), Point(0.25f, 0.75f).clampedOrNull())
        assertEquals(null, Point(Float.NaN, 0.5f).clampedOrNull())
        assertEquals(null, Point(0.5f, Float.POSITIVE_INFINITY).clampedOrNull())
        assertFalse(Point(1.01f, 0.5f).isWithinUnitSquare())
        assertTrue(Point(0.5f, 0.5f).isWithinUnitSquare())
    }

    @Test
    fun identifierValidationMatchesProtocolRegex() {
        assertTrue(isValidStrokeId("c-7f3a91d2-1-a1b2c3"))
        assertTrue(isValidStrokeId("stroke-0001"))
        assertFalse(isValidStrokeId("short"))
        assertFalse(isValidStrokeId("stroke id 0001"))
        assertFalse(isValidStrokeId("a".repeat(65)))
        assertTrue(isValidClientId("c-7f3a91d2"))
        assertFalse(isValidClientId("c-bad"))
        assertFalse(isValidClientId("c-7f3a 91d2"))
    }
}
