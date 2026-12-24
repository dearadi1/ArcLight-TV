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
    private val remember: (String, Boolean) -> Unit,
) {
    class Peer(val name: String, val device: String, var manager: Boolean) {
        val token = secret()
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
        users.values.removeAll { !it.online && time - it.lastSeen >= 10 * 60_000 }
    }
    val peers get() = users.values.toList()

    fun enter(ticket: String, session: String, proof: String, platform: String): Peer? {
        expire()
        val user = if (ticket.isEmpty()) users[session] ?: return null else {
            if (ticket != code || users.size >= 8) return null
            code = ""
            val key = if (proof.matches(Regex("[0-9a-f]{48}"))) digest(proof) else ""
            val label = when (platform) {
                "iPhone", "iPad", "Android" -> platform
                else -> "浏览器"
            }
            Peer(label + " · " + (++number), key, key.isNotEmpty() && trusted(key)).also { users[it.token] = it }
        }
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
        if (peer.device.isNotEmpty()) remember(peer.device, manager && persist)
        peer.manager = manager
        peer.permissions++
    }
    fun disconnect(peer: Peer, forget: Boolean = true) {
        if (users.remove(peer.token) != null) {
            peer.online = false
            if (forget && peer.device.isNotEmpty()) remember(peer.device, false)
        }
    }
    fun clear() {
        hide()
        users.values.forEach { it.online = false }
        users.clear()
    }
}
