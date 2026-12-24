package tv.arclight.remote

import java.net.Inet4Address
import java.net.InetAddress
import java.security.MessageDigest
import java.security.SecureRandom

private val random = SecureRandom()
private fun ByteArray.hex() = joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
internal fun secret() = ByteArray(24).also(random::nextBytes).hex()
internal fun digest(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).hex()

internal fun lanAddress(address: InetAddress) = address is Inet4Address && address.isSiteLocalAddress

internal class RemoteError(val reason: String) : Exception(reason)
internal fun requireRemote(ok: Boolean, reason: String) {
    if (!ok) throw RemoteError(reason)
}

/** Mutated on the UI dispatcher only. A reconnect replaces the old socket, not its permissions. */
internal class RemoteAccess(
    private val now: () -> Long,
    private val trusted: (String) -> Boolean,
    private val rememberedSession: (String, String) -> Boolean,
    private val remember: (Peer, Boolean) -> Unit,
) {
    class Peer(val name: String, val device: String, var manager: Boolean, val token: String = secret()) {
        var connection = 0L
        var lastSeen = 0L
        var online = false
        var permissions = 0
        var lastCall = 0L
        var credits = 30.0
        fun allow(now: Long): Boolean {
            credits = (credits + (now - lastCall).coerceAtLeast(0) / 80.0).coerceAtMost(30.0)
            lastCall = now
            if (credits < 1.0) return false
            credits--
            return true
        }
    }

    private val users = mutableMapOf<String, Peer>()
    private var number = 0
    var code = ""
        private set
    var deadline = 0L
        private set
    fun issue(): String {
        deadline = now() + 120_000
        code = secret()
        return code
    }
    fun hide() { code = ""; deadline = 0 }
    fun expire() {
        val time = now()
        if (time >= deadline) hide()
        users.values.removeAll {
            val timeout = if (it.device.isEmpty()) 10 * 60_000L else 12 * 60 * 60_000L
            !it.online && time - it.lastSeen >= timeout
        }
    }
    val peers get() = users.values.toList()

    fun enter(ticket: String, session: String, proof: String, platform: String): Peer? {
        expire()
        val scanning = ticket.isNotEmpty()
        if (scanning && ticket != code) return null
        val key = if (credential.matches(proof)) digest(proof) else ""
        val known = if (key.isNotEmpty()) users.values.find { it.device == key } else null
        val resumed = users[session]?.takeIf { it.device == key }
        val existing = if (scanning) known ?: resumed else resumed
        val user = existing ?: run {
            // A device name is never an identity. Restoring after a restart requires both
            // browser credentials and a still-valid, explicit TV grant for that session.
            val approved = key.isNotEmpty() && trusted(key)
            val restore = approved && credential.matches(session) && rememberedSession(key, session)
            if (!scanning && (!restore || known != null)) return null
            if (users.size >= 8) {
                val oldest = users.values.filterNot { it.online }.minByOrNull { it.lastSeen } ?: return null
                users.remove(oldest.token)
            }
            val label = when (platform) {
                "iPhone", "iPad", "Android" -> platform
                else -> "浏览器"
            }
            Peer(label + " · " + (++number), key, approved, if (restore) session else secret())
        }
        // Keep the scanned peer last for the TV's connection notice, even on a repeat scan.
        if (scanning || (users.isEmpty() && code.isNotEmpty())) {
            code = ""
            users.remove(user.token)
        }
        users[user.token] = user
        user.connection++
        user.online = true
        user.lastSeen = now()
        return user
    }

    fun current(token: String) = users[token]?.takeIf { it.online }
    fun leave(peer: Peer, connection: Long) {
        if (connection == peer.connection) {
            peer.online = false
            peer.lastSeen = now()
        }
    }
    fun grant(peer: Peer, manager: Boolean, persist: Boolean = false) {
        if (users[peer.token] !== peer) return
        if (peer.device.isNotEmpty()) remember(peer, manager && persist)
        peer.manager = manager
        peer.permissions++
    }
    fun disconnect(peer: Peer) {
        if (users[peer.token] !== peer) return
        users.remove(peer.token)
        peer.online = false
        if (peer.device.isNotEmpty()) remember(peer, false)
    }
    fun clear() {
        hide()
        users.values.forEach { it.online = false }
        users.clear()
    }

    private companion object {
        val credential = Regex("[0-9a-f]{48}")
    }
}
