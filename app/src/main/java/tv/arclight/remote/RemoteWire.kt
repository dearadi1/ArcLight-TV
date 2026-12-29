package tv.arclight.remote

import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.cio.*
import io.ktor.server.engine.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.server.websocket.*
import io.ktor.utils.io.jvm.javaio.*
import io.ktor.websocket.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import org.json.JSONArray
import org.json.JSONObject
import tv.arclight.data.CONFIG_LIMIT
import java.io.InputStream
import kotlin.time.Duration.Companion.seconds

internal fun json(vararg fields: Pair<String, Any?>) = JSONObject().also { obj ->
    fields.forEach { (key, value) -> obj.put(key, value) }
}
internal fun <T> Iterable<T>.array(transform: (T) -> Any) = JSONArray().also { a -> forEach { a.put(transform(it)) } }

internal class Caller(val peer: RemoteAccess.Peer) {
    private val connection = peer.connection
    private val permissions = peer.permissions
    fun check(manager: Boolean = false) {
        requireRemote(peer.online && peer.connection == connection && peer.permissions == permissions, "连接已改变，请重试")
        requireRemote(!manager || peer.manager, "请在投影上允许管理")
    }
}

internal interface RemoteHost {
    val access: RemoteAccess
    fun asset(file: String): ByteArray?
    fun state(peer: RemoteAccess.Peer): JSONObject
    suspend fun command(caller: Caller, message: JSONObject): JSONObject
    suspend fun upload(caller: Caller, picture: Boolean, input: InputStream): JSONObject
    suspend fun export(caller: Caller): ByteArray
    suspend fun cover(caller: Caller, id: String, photo: Boolean): ByteArray?
}

/** The only public data is the web app and the bundled wallpaper thumbnails.
 * Ticket and session credentials never occur in an HTTP path, query or cookie. */
internal class RemoteWire(
    private val host: RemoteHost, private val ip: String, private val port: Int,
    private val ui: CoroutineDispatcher = Dispatchers.Main.immediate,
) {
    val address = "http://${ip}:${port}"
    private val connections = Semaphore(16)
    private val uploads = Semaphore(1)
    private val covers = Semaphore(3)
    @Volatile private var stopped = false
    private val server = embeddedServer(CIO, configure = {
        connector { host = ip; port = this@RemoteWire.port }
        connectionIdleTimeoutSeconds = 25
    }) {
        install(WebSockets) {
            pingPeriod = 12.seconds
            timeout = 12.seconds
            maxFrameSize = 48 * 1024L
        }
        routing {
            get("/") { resource(call, "index.html", ContentType.Text.Html) }
            get("/remote.css") { resource(call, "remote.css", ContentType.Text.CSS) }
            get("/connection.js") { resource(call, "connection.js", ContentType.Application.JavaScript) }
            get("/remote.js") { resource(call, "remote.js", ContentType.Application.JavaScript) }
            get("/theme/{name}") {
                val name = call.parameters["name"].orEmpty()
                if (name in setOf("orbit", "forest", "rain", "dawn", "cinema")) {
                    resource(call, name, ContentType.parse("image/webp"))
                } else call.respond(HttpStatusCode.NotFound)
            }
            post("/config") { body(call, false) }
            post("/picture") { body(call, true) }
            post("/cover") { image(call, false) }
            post("/photo") { image(call, true) }
            post("/export") {
                val caller = authenticated(call, manager = true) ?: return@post call.respond(HttpStatusCode.Forbidden)
                if (!uploads.tryAcquire()) return@post call.respond(HttpStatusCode.TooManyRequests)
                try {
                    val data = withContext(ui) { host.export(caller).also { caller.check(true) } }
                    call.response.header(HttpHeaders.ContentDisposition, "attachment; filename=\"ArcLight-sites.json\"")
                    call.response.header("X-Content-Type-Options", "nosniff")
                    call.respondBytes(data, ContentType.Application.Json)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: RemoteError) {
                    call.respond(HttpStatusCode.Forbidden)
                } catch (_: Exception) {
                    call.respond(HttpStatusCode.BadRequest)
                } finally { uploads.release() }
            }
            webSocket("/live") {
                if (!allowed(call) || !connections.tryAcquire()) {
                    close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "unavailable"))
                    return@webSocket
                }
                try { session(this) }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { /* Closed socket or malformed frame. Never log input. */ }
                finally { connections.release() }
            }
        }
    }

    private fun allowed(call: ApplicationCall, origin: Boolean = true): Boolean {
        val headers = call.request.headers
        return !stopped && headers[HttpHeaders.Host] == "${ip}:${port}" &&
            (!origin || headers[HttpHeaders.Origin] == address)
    }

    private suspend fun resource(call: ApplicationCall, file: String, type: ContentType) {
        if (!allowed(call, false)) return call.respond(HttpStatusCode.Forbidden)
        call.response.header("Content-Security-Policy", "default-src 'none'; script-src 'self'; style-src 'self' 'unsafe-inline'; " +
            "img-src 'self' blob: $posterOrigins; connect-src 'self' ws://${ip}:${port}; frame-ancestors 'none'; base-uri 'none'; form-action 'none'")
        call.response.header("X-Content-Type-Options", "nosniff")
        call.response.header("Referrer-Policy", "no-referrer")
        call.response.header(HttpHeaders.CacheControl, "no-store")
        val bytes = withContext(Dispatchers.IO) { host.asset(file) } ?: return call.respond(HttpStatusCode.NotFound)
        call.respondBytes(bytes, type)
    }

    private suspend fun authenticated(call: ApplicationCall, manager: Boolean = false): Caller? {
        if (!allowed(call)) return null
        call.response.header(HttpHeaders.CacheControl, "no-store")
        val token = call.request.headers["X-Session"] ?: return null
        return withContext(ui) { host.access.current(token)?.takeIf { !manager || it.manager }?.let(::Caller) }
    }

    private suspend fun image(call: ApplicationCall, photo: Boolean) {
        val caller = authenticated(call, manager = photo) ?: return call.respond(HttpStatusCode.Forbidden)
        if (!covers.tryAcquire()) return call.respond(HttpStatusCode.TooManyRequests)
        try {
            val id = call.request.headers["X-Item"].orEmpty()
            val image = withContext(ui) { host.cover(caller, id, photo).also { caller.check(photo) } }
            if (image != null) call.respondBytes(image, ContentType.Image.JPEG)
            else call.respond(HttpStatusCode.NotFound)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            call.respond(HttpStatusCode.NotFound)
        } finally { covers.release() }
    }

    private suspend fun body(call: ApplicationCall, picture: Boolean) {
        val caller = authenticated(call, manager = true) ?: return call.respond(HttpStatusCode.Forbidden)
        val limit = if (picture) 32 * 1024 * 1024 else CONFIG_LIMIT
        val length = call.request.contentLength() ?: -1
        if (length !in 1L..limit.toLong()) return call.respond(HttpStatusCode.PayloadTooLarge)
        if (!uploads.tryAcquire()) return call.respond(HttpStatusCode.TooManyRequests)
        try {
            val reply = withTimeout(60_000) {
                val input = call.receiveChannel().toInputStream()
                input.use { withContext(ui) { caller.check(true); host.upload(caller, picture, it) } }
            }
            call.respondText(reply.toString(), ContentType.Application.Json)
        } catch (_: TimeoutCancellationException) {
            call.respond(HttpStatusCode.RequestTimeout)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val message = (e as? RemoteError)?.reason ?: if (picture) "无法读取图片" else "无法读取配置，请检查 sites 数组"
            call.respondText(json("error" to message).toString(), ContentType.Application.Json, HttpStatusCode.BadRequest)
        } finally { uploads.release() }
    }

    // Commands are flat objects with at most a single list of opaque item IDs. Bound nesting
    // before entering Android's recursive JSON parser, including on unauthenticated frames.
    private fun decode(text: String): JSONObject {
        require(text.length <= 48 * 1024 && text.count { it == '{' || it == '[' } <= 64)
        return JSONObject(text)
    }

    private suspend fun session(socket: DefaultWebSocketServerSession) = with(socket) {
        val hello = withTimeoutOrNull(5_000) { (incoming.receive() as? Frame.Text)?.readText() }
        val fields = hello?.takeIf { it.length <= 1024 }?.let(::decode)
        val (peer, connection) = withContext(ui) {
            if (stopped || fields == null) null else host.access.enter(
                fields.optString("ticket"), fields.optString("session"), fields.optString("proof"), fields.optString("platform")
            )?.let { it to it.connection }
        } ?: run {
            send(json("expired" to true).toString())
            close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "expired"))
            return@with
        }
        try {
            send(json("session" to peer.token).toString())
            val pending = Semaphore(5)
            coroutineScope {
                val updates = launch {
                    var last = ""
                    while (isActive) {
                        val snapshot = withContext(ui) {
                            when {
                                peer.connection != connection -> json("expired" to true, "replaced" to true)
                                stopped || !peer.online -> json("expired" to true)
                                else -> json("state" to host.state(peer))
                            }
                        }
                        if (snapshot.has("expired")) {
                            send(snapshot.toString())
                            close(CloseReason(CloseReason.Codes.NORMAL, "closed"))
                            break
                        }
                        val next = snapshot.toString()
                        if (last != next) { send(next); last = next }
                        delay(500)
                    }
                }
                try {
                    for (frame in incoming) {
                        if (frame !is Frame.Text) break
                        val message = decode(frame.readText())
                        val id = message.getInt("id")
                        val caller = withContext(ui) {
                            if (stopped || !peer.online || peer.connection != connection ||
                                !peer.allow(System.nanoTime() / 1_000_000)) null else Caller(peer)
                        }
                        if (caller != null && message.optString("op") == "leave") {
                            withContext(ui) { caller.check(); host.access.disconnect(peer) }
                            send(json("expired" to true).toString())
                            break
                        }
                        if (caller == null || !pending.tryAcquire()) {
                            send(json("id" to id, "error" to "操作过于频繁").toString())
                            continue
                        }
                        launch {
                            try {
                                val result = withTimeout(45_000) {
                                    withContext(ui) {
                                        caller.check()
                                        host.command(caller, message).also { caller.check() }
                                    }
                                }
                                send(json("id" to id, "result" to result).toString())
                            } catch (_: TimeoutCancellationException) {
                                send(json("id" to id, "error" to "请求超时，请重试").toString())
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                send(json("id" to id, "error" to ((e as? RemoteError)?.reason ?: "操作失败，请检查网络或重试")).toString())
                            } finally { pending.release() }
                        }
                    }
                } finally {
                    updates.cancel()
                    coroutineContext.cancelChildren()
                }
            }
        } finally {
            withContext(NonCancellable + ui) { host.access.leave(peer, connection) }
        }
    }

    suspend fun start() {
        server.startSuspend(wait = false)
        server.engine.resolvedConnectors()
    }

    fun stop() {
        stopped = true
        server.stop(0, 800)
    }
}
