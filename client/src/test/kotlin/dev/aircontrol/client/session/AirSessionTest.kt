package dev.aircontrol.client.session

import dev.aircontrol.app.protocol.AirMessage
import dev.aircontrol.app.protocol.Error as ProtocolError
import dev.aircontrol.app.protocol.Hello
import dev.aircontrol.app.protocol.Output
import dev.aircontrol.app.protocol.Ping
import dev.aircontrol.app.protocol.Pong
import dev.aircontrol.app.protocol.Prompt
import dev.aircontrol.app.protocol.Screenshot
import dev.aircontrol.app.protocol.ScreenshotReq
import io.ktor.server.application.install
import io.ktor.server.engine.ApplicationEngine
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** AirSession 集成测试：内嵌 ktor server 协议桩 + runTest，端口 0 随机。 */
class AirSessionTest {

    private val stubJson = Json {
        classDiscriminator = "type"
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val pinOfStub = AtomicReference<String>("")
    private var engine: ApplicationEngine? = null

    private fun startStub(pin: String): Int {
        pinOfStub.set(pin)
        val e = embeddedServer(Netty, port = 0) {
            install(WebSockets)
            routing {
                webSocket("/ws") { stubHandle() }
            }
        }
        engine = e
        e.start(wait = false)
        return runBlocking { e.resolvedConnectors().first().port }
    }

    /** 最小协议桩：pin 校验 + prompt/ping/screenshot_req 应答（正确 pin 时静默，与 daemon 一致）。 */
    private suspend fun io.ktor.websocket.WebSocketSession.stubHandle() {
        val pin = pinOfStub.get()
        val first = withTimeoutOrNull(5_000) { incoming.receive() }
        val hello = first?.let { frame ->
            runCatching {
                stubJson.decodeFromString(AirMessage.serializer(), (frame as Frame.Text).readText())
            }.getOrNull()
        }
        if (hello !is Hello || hello.pin != pin) {
            send(Frame.Text(stubJson.encodeToString(AirMessage.serializer(), ProtocolError("E_AUTH", "pin mismatch"))))
            close(CloseReason(CloseReason.Codes.NORMAL, "auth failed"))
            return
        }
        for (frame in incoming) {
            if (frame !is Frame.Text) continue
            when (val msg = runCatching {
                stubJson.decodeFromString(AirMessage.serializer(), frame.readText())
            }.getOrNull()) {
                is Prompt -> send(Frame.Text(stubJson.encodeToString(AirMessage.serializer(), Output("echo:${msg.text}"))))
                is Ping -> send(Frame.Text(stubJson.encodeToString(AirMessage.serializer(), Pong(msg.ts))))
                is ScreenshotReq -> send(Frame.Text(stubJson.encodeToString(AirMessage.serializer(), Screenshot("ZmFrZQ=="))))
                else -> Unit
            }
        }
    }

    @AfterTest
    fun tearDown() {
        engine?.stop(1_000, 5_000)
        engine = null
    }

    /** SharedFlow 无 replay：每例先起收集协程保底，避免 tryEmit 无订阅者丢帧。 */
    private fun CoroutineScope.collectMessages(session: AirSession): Job =
        launch(start = CoroutineStart.UNDISPATCHED) { session.messages.collect {} }

    @Test
    fun `correct pin reaches Ready`() = runBlocking {
        val port = startStub("424242")
        val session = AirSession("127.0.0.1", port, "424242")
        val collector = collectMessages(session)
        withRealTimeout {
            session.connect()
            assertEquals(SessionState.Ready, session.state.value)
            session.close()
        }
        collector.cancelAndJoin()
    }

    @Test
    fun `wrong pin falls to Closed and throws`() = runBlocking {
        val port = startStub("424242")
        val session = AirSession("127.0.0.1", port, "000000")
        val collector = collectMessages(session)
        withRealTimeout {
            val ex = assertFailsWith<AirSessionException> { session.connect() }
            assertTrue(ex.message.orEmpty().contains("auth failed"))
        }
        val state = session.state.value
        assertTrue(state is SessionState.Closed, "expected Closed but was $state")
        session.close()
        collector.cancelAndJoin()
    }

    @Test
    fun `prompt yields Output`() = runBlocking {
        val port = startStub("424242")
        val session = AirSession("127.0.0.1", port, "424242")
        val collector = collectMessages(session)
        withRealTimeout {
            session.connect()
            val reply = async(start = CoroutineStart.UNDISPATCHED) {
                session.messages.first { it is Output }
            }
            session.sendPrompt("ls -la")
            val got = withTimeout(5_000) { reply.await() } as Output
            assertEquals("echo:ls -la", got.data)
            session.close()
        }
        collector.cancelAndJoin()
    }

    @Test
    fun `screenshot_req yields base64 via requestScreenshot`() = runBlocking {
        val port = startStub("424242")
        val session = AirSession("127.0.0.1", port, "424242")
        val collector = collectMessages(session)
        withRealTimeout {
            session.connect()
            val b64 = withTimeout(5_000) { session.requestScreenshot() }
            assertEquals("ZmFrZQ==", b64)
            session.close()
        }
        collector.cancelAndJoin()
    }

    @Test
    fun `ping yields Pong on shared flow`() = runBlocking {
        val port = startStub("424242")
        val session = AirSession("127.0.0.1", port, "424242")
        val collector = collectMessages(session)
        withRealTimeout {
            session.connect()
            val reply = async(start = CoroutineStart.UNDISPATCHED) {
                session.messages.first { it is Pong }
            }
            session.ping()
            val got = withTimeout(5_000) { reply.await() } as Pong
            assertTrue(got.ts > 0)
            session.close()
        }
        collector.cancelAndJoin()
    }

    @Test
    fun `connection refused falls to Closed`() = runBlocking {
        val port = startStub("424242")
        engine?.stop(0, 0) // 先拿随机端口再关掉，保证连接被拒
        val session = AirSession("127.0.0.1", port, "424242")
        withRealTimeout {
            assertFailsWith<AirSessionException> { session.connect() }
        }
        assertTrue(session.state.value is SessionState.Closed)
    }

    /** 真实网络用例用 runBlocking，避免 runTest 把 Netty 的未捕获异常记到下一条。 */
    private suspend fun <T> withRealTimeout(block: suspend () -> T): T =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { block() }
}
