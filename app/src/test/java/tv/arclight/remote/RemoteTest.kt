package tv.arclight.remote

import org.junit.Assert.*
import org.junit.Test
import tv.arclight.data.Choice
import tv.arclight.data.Episode
import tv.arclight.data.Film
import tv.arclight.data.Line
import java.net.InetAddress

class RemoteTest {
    private var now = 50L
    private val allowed = mutableSetOf<String>()
    private val remembered = mutableMapOf<String, String>()
    private val access = RemoteAccess({ now }, { it in allowed },
        { key, token -> remembered[key] == digest(token) }) { peer, value ->
        if (value) {
            allowed.add(peer.device)
            remembered[peer.device] = digest(peer.token)
        } else {
            allowed.remove(peer.device)
            remembered.remove(peer.device)
        }
    }
    private val proof = secret()
    private fun enter(ticket: String = access.issue(), session: String = "", proof: String = this.proof) =
        access.enter(ticket, session, proof, "Android")

    @Test fun onlyPrivateIpv4AddressesCanBeAdvertised() {
        listOf("192.168.1.8", "172.16.0.1", "172.31.254.5", "10.0.0.7").forEach {
            assertTrue(it, lanAddress(InetAddress.getByName(it)))
        }
        listOf("127.0.0.1", "0.0.0.0", "::1", "fc00::1", "169.254.1.2", "172.32.0.1", "203.0.113.5").forEach {
            assertFalse(it, lanAddress(InetAddress.getByName(it)))
        }
    }

    @Test fun ticketIsSingleUseExpiresAtTwoMinutesAndCanBeHiddenOrReplaced() {
        val first = access.issue()
        val replaced = access.issue()
        assertNotEquals(first, replaced)
        assertNull(enter(first))
        now += 119_999
        val guest = requireNotNull(enter(replaced))
        assertFalse(guest.manager)
        assertNull(enter(replaced))
        val expiring = access.issue()
        now += 120_000
        assertNull(enter(expiring))
        val hidden = access.issue()
        access.hide()
        assertNull(enter(hidden))
        assertNull(enter("", ""))
        assertNull(enter("wrong", guest.token))
        access.clear()
        assertNull(enter("", guest.token))
    }

    @Test fun permissionChangesInvalidateAlreadyStartedWorkAndVisitorCannotEscalate() {
        val peer = requireNotNull(enter())
        val visitor = Caller(peer)
        visitor.check()
        assertThrows(RemoteError::class.java) { visitor.check(true) }
        access.grant(peer, true)
        assertThrows(RemoteError::class.java) { visitor.check() }
        val owner = Caller(peer)
        owner.check(true)
        access.grant(peer, false)
        assertThrows(RemoteError::class.java) { owner.check(true) }
        access.grant(peer, true)
        assertThrows(RemoteError::class.java) { owner.check(true) }
        val current = Caller(peer)
        access.disconnect(peer)
        assertThrows(RemoteError::class.java) { current.check() }
        assertNull(enter("", peer.token))
        assertNull(access.current(peer.token))
        for (op in listOf("favorite", "remove", "first", "dequeue", "playItem", "timer", "seriesFirst", "wall", "key",
            "photos", "selectPhoto", "deletePhoto", "export",
            "type", "preview", "apply", "undo", "automatic", "reduced", "track", "skip", "mark", "exit")) {
            assertFalse(op, op in visitorActions)
        }
    }

    @Test fun trustRequiresConsentAndBothCredentialsAfterRestart() {
        val guest = requireNotNull(enter())
        access.grant(guest, true)
        assertTrue(allowed.isEmpty())
        access.clear()
        val again = requireNotNull(enter())
        assertFalse(again.manager)
        access.grant(again, true, true)
        assertEquals(setOf(digest(proof)), allowed)
        assertFalse(proof in allowed)
        access.clear()
        assertNull(enter("", again.token, secret()))
        assertNull(enter("", secret()))
        assertNull(enter(""))
        val restored = requireNotNull(enter("", again.token))
        assertTrue(restored.manager)
        access.clear()
        allowed.clear() // TV grant expired or was revoked while the phone was away
        assertNull(enter("", again.token))
        allowed.add(digest(proof))
        assertFalse(requireNotNull(enter(proof = secret())).manager)
        val trusted = requireNotNull(enter())
        assertTrue(trusted.manager)
        access.disconnect(trusted)
        assertFalse(requireNotNull(enter()).manager)
        val anonymous = requireNotNull(enter(proof = "short"))
        access.grant(anonymous, true, true)
        assertTrue(allowed.isEmpty())
    }

    @Test fun rescanningReusesOneDeviceAndNeverCombinesTwoIphonesByName() {
        fun scan(device: String) = requireNotNull(access.enter(access.issue(), "", device, "iPhone"))
        val a = scan(proof)
        access.grant(a, true)
        val prior = Caller(a)
        val b = scan(secret())
        assertFalse(b.manager)
        assertNotEquals(a.name, b.name)
        assertSame(a, scan(proof))
        assertEquals(2, access.peers.size)
        assertTrue(a.manager)
        assertSame(a, access.peers.last())
        assertThrows(RemoteError::class.java) { prior.check() }
        assertNull(enter("", a.token, secret()))
        access.leave(a, a.connection)
        assertSame(a, scan(proof))
        assertEquals(2, access.peers.size)
        access.disconnect(a)
        assertNull(enter("", a.token))
        assertFalse(scan(proof).manager)
    }

    @Test fun rememberedBrowserCanReturnForTwelveHoursButAnonymousTabExpiresInTenMinutes() {
        val known = requireNotNull(enter())
        val anonymous = requireNotNull(enter(proof = ""))
        access.leave(known, known.connection)
        access.leave(anonymous, anonymous.connection)
        now += 600_000
        assertNull(enter("", anonymous.token, ""))
        now += 11 * 60 * 60_000 + 49 * 60_000
        assertSame(known, enter("", known.token))
        access.leave(known, known.connection)
        now += 12 * 60 * 60_000
        assertNull(enter("", known.token))
    }

    @Test fun aLateCloseCannotDisconnectANewSocketAndRejoinWindowIsLimited() {
        val peer = requireNotNull(enter())
        val old = peer.connection
        val call = Caller(peer)
        assertSame(peer, enter("", peer.token))
        assertThrows(RemoteError::class.java) { call.check() }
        access.leave(peer, old)
        assertTrue(peer.online)
        access.leave(peer, peer.connection)
        assertNull(access.current(peer.token))
        now += 12 * 60 * 60_000 - 1
        assertSame(peer, enter("", peer.token))
        access.leave(peer, peer.connection)
        now += 12 * 60 * 60_000
        assertNull(enter("", peer.token))
    }

    @Test fun limitIsPerSessionAndHasABoundedBurst() {
        val first = requireNotNull(enter())
        repeat(7) { assertNotNull(enter(proof = secret())) }
        assertNull(enter(proof = secret()))
        assertSame(first, enter())
        assertEquals(8, access.peers.size)
        repeat(30) { assertTrue(first.allow(now)) }
        assertFalse(first.allow(now + 79))
        assertTrue(first.allow(now + 80))
        assertTrue(access.peers.first().allow(now))
        access.disconnect(first)
        assertNotNull(enter())
    }

    @Test fun originalPosterIsPreferredAndBackupRespectsImagePolicy() {
        val film = Film("a", "测试", "1", "片名", poster = "http://fixture.invalid/original",
            backdrop = "https://fixture.invalid/backdrop")
        assertEquals(listOf(film.backdrop), film.coverCandidates(false).map { it.toString() })
        assertEquals(listOf(film.poster, film.backdrop), film.coverCandidates(true).map { it.toString() })
        assertEquals(1, film.copy(poster = film.backdrop).coverCandidates(false).size)
        assertTrue(film.copy(backdrop = "not an address").coverCandidates(false).isEmpty())
    }

    private fun choice(id: String, episode: Int = 0): Choice {
        val film = Film("a", "测试", id, "样片", "2026", "电视剧",
            lines = listOf(Line("线路", listOf(Episode("第一集","old-1"), Episode("第二集","old-2")))))
        return Choice(film, 0, episode)
    }
    private val plan = ViewingPlan { now }
    private fun add(id: String, episode: Int = 0) = plan.add(choice(id, episode), false, 1200, "访客")

    @Test fun queueIsOrderedAllowsDistinctEpisodesAndNeverKeepsSignedPlaybackLinks() {
        add("1")
        add("1", 1)
        assertThrows(RemoteError::class.java) { add("1", 1) }
        add("2")
        val last = plan.items.last()
        assertTrue(last.film.lines.isEmpty())
        assertEquals(1200L, last.position)
        assertEquals(AfterEpisode.QUEUE, plan.afterEpisode(hasNext = true, seriesFirst = false))
        plan.first(last.id)
        assertEquals(listOf("2", "1", "1"), plan.items.map { it.film.vodId })
        plan.remove(last.id)
        assertThrows(RemoteError::class.java) { plan.get(last.id) }
        repeat(48) { add("item-" + it) }
        assertThrows(RemoteError::class.java) { add("full") }
        plan.clear()
        assertEquals(AfterEpisode.STOP, plan.afterEpisode(hasNext = false, seriesFirst = false))
    }

    @Test fun queuedEpisodesAndSeriesPlaybackHaveOneSuccessorAndNeverRepeatAnEpisode() {
        assertEquals(AfterEpisode.SERIES, plan.afterEpisode(true, false))
        add("1", 1)
        add("2")
        assertEquals(AfterEpisode.QUEUE, plan.afterEpisode(true, false))
        assertEquals(AfterEpisode.SERIES, plan.afterEpisode(true, true))
        assertEquals(AfterEpisode.QUEUE, plan.afterEpisode(false, true))
        plan.started(choice("2", 1))
        assertEquals(2, plan.items.size)
        plan.started(choice("1", 1))
        assertEquals("2", plan.items.single().film.vodId)
        plan.timer(-1)
        assertEquals(AfterEpisode.PAUSE, plan.afterEpisode(true, true))
        assertEquals(AfterEpisode.PAUSE, plan.afterEpisode(true, false))
        plan.timer(30)
        assertEquals(AfterEpisode.SERIES, plan.afterEpisode(true, true))
        now += plan.remaining
        assertEquals(AfterEpisode.PAUSE, plan.afterEpisode(true, true))
        assertEquals(AfterEpisode.PAUSE, plan.afterEpisode(false, false))
    }

    @Test fun autoAdvanceMatchesTheRequestedSourceAndLabelAfterRefreshOrFailsClosed() {
        add("1", 1)
        val item = plan.items.single()
        val original = choice("1").film
        val newEpisode = Episode("第二集","fresh")
        val line = Line("线路", listOf(newEpisode))
        assertEquals("fresh", item.restore(original.copy(lines = listOf(line)))?.episode?.url)
        assertNull(item.restore(original.copy(vodId = "other")))
        assertNull(item.restore(original.copy(lines = listOf(line,line))))
        assertNull(item.restore(original.copy(lines = listOf(line.copy(name = "另一条线路")))))
        assertNull(item.restore(original.copy(lines = listOf(line.copy(episodes = listOf(newEpisode,newEpisode))))))
    }

    @Test fun sleepIsMonotonicOneShotAndTakesPriorityOverTheQueue() {
        assertThrows(RemoteError::class.java) { plan.timer(1) }
        for (minutes in listOf(30,60,90)) {
            plan.timer(minutes)
            assertEquals(minutes, plan.minutes)
            assertEquals(minutes * 60_000L, plan.remaining)
            now += plan.remaining - 1
            assertFalse(plan.consumeSleep(true))
            now++
            assertTrue(plan.consumeSleep(false))
            assertEquals(0, plan.minutes)
            assertFalse(plan.consumeSleep(false))
        }
        plan.timer(-1)
        assertEquals(AfterEpisode.PAUSE, plan.afterEpisode(true, true))
        add("1")
        assertFalse(plan.consumeSleep(false))
        assertTrue(plan.consumeSleep(true))
        assertFalse(plan.consumeSleep(true))
        assertEquals(1, plan.items.size)
        plan.timer(60)
        plan.clear()
        assertEquals(0L, plan.remaining)
        assertEquals(AfterEpisode.STOP, plan.afterEpisode(false, false))
    }

    @Test fun displayStringsDoNotExposeRawLinks() {
        assertEquals("样片 …", "样片 https://demo.invalid/path?key=example".display())
        assertEquals("…", "www.example.invalid/a".display())
        assertEquals(400, "字".repeat(550).display().length)
    }
}
