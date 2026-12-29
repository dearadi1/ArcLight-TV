package tv.arclight.remote

import androidx.media3.common.C
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import tv.arclight.Theater
import tv.arclight.data.Matching
import tv.arclight.data.SkipPart
import tv.arclight.data.favoriteFor
import tv.arclight.data.lineLabel
import tv.arclight.download.playbackCopy
import tv.arclight.playback.Playback
import tv.arclight.playback.alternatives
import tv.arclight.ui.optionsFor
import tv.arclight.ui.playSpeeds

private val trackTypes = mapOf("audio" to C.TRACK_TYPE_AUDIO, "text" to C.TRACK_TYPE_TEXT, "video" to C.TRACK_TYPE_VIDEO)

internal class RemotePlayer(private val vm: Theater) {
    private var attached: Playback? = null
    private var playerNumber = 0
    private var volume = 100
    private var muted = false
    val current get() = attached?.takeIf { it.initial === vm.viewing }

    fun attach(c: Playback) {
        attached = c
        playerNumber++
        applyVolume(c)
    }
    fun detach(c: Playback) { if (attached === c) attached = null }
    private fun applyVolume(c: Playback) { c.player.volume = if (muted) 0f else volume / 100f }
    private fun id(c: Playback) = "${playerNumber}-${c.generation}"

    fun snapshot(catalog: RemoteCatalog, manager: Boolean): JSONObject? {
        val c = current ?: return null
        val choice = c.choice
        val film = choice.film
        val key = catalog.current(film)
        return json(
            "pid" to id(c), "key" to key, "title" to film.title.display(),
            "source" to (if (c.saved != null) "本地" else film.siteName.display()),
            "line" to (c.saved?.meta?.line ?: choice.track.name).display(),
            "specs" to c.playingLabel.display(), "subtitle" to c.playingSubtitles.display(),
            "audio" to c.playingAudio.display(), "episode" to choice.episode.label.display(),
            "index" to choice.index, "count" to choice.track.episodes.size,
            "seriesFirst" to c.seriesFirst, "after" to c.afterEpisode.name,
            "nextEpisode" to c.usableNext()?.episode?.label?.display(),
            "publicPoster" to film.publicPoster(),
            "image" to (film.poster.isNotEmpty() || film.backdrop.isNotEmpty()),
            "favorite" to (manager && vm.library.value.favoriteFor(film) != null),
            "position" to c.progress, "length" to c.length, "buffered" to c.buffered,
            "playing" to (c.player.playWhenReady && !c.ended && c.failure.isBlank()),
            "ended" to c.ended, "searching" to c.searching, "buffering" to c.buffering,
            "failure" to c.failure.display(), "switchable" to c.canSwitch, "demo" to c.initial.demo,
            "speed" to c.speed, "crop" to c.crop, "size" to c.size, "changes" to c.changes,
            "stalls" to c.count, "seconds" to c.seconds, "waiting" to c.waiting,
            "volume" to volume, "muted" to muted, "automaticSkip" to c.skipOptions?.automatic,
            "intro" to c.skipOptions?.marks?.intro, "credits" to c.skipOptions?.marks?.credits,
        )
    }

    private fun tracks(c: Playback): JSONObject {
        val options = JSONObject()
        trackTypes.forEach { (key, type) ->
            val list = c.tracks.optionsFor(type)
            if (list.isNotEmpty()) options.put(key, list.array { json("name" to it.name.display(), "active" to it.selected) })
        }
        return options
    }

    suspend fun handle(caller: Caller, catalog: RemoteCatalog, msg: JSONObject): JSONObject {
        val c = current ?: throw RemoteError("投影没有在播放")
        fun checkCurrent() {
            caller.check()
            requireRemote(current === c && msg.optString("pid") == id(c), "播放内容已改变，请刷新")
        }
        checkCurrent()
        val param = msg.optInt("value", -1)
        when (msg.getString("op")) {
            "pause" -> if (!c.ended && c.failure.isEmpty()) c.player.pause()
            "resume" -> if (c.ended || !c.player.playWhenReady) c.toggle()
            "retry" -> if (c.failure.isNotEmpty()) c.retry()
            "seek" -> {
                requireRemote(c.length > 0 && c.player.isCurrentMediaItemSeekable, "当前无法定位")
                c.seekTo(msg.getLong("value").coerceIn(0, c.length))
            }
            "jump" -> c.seek(param.coerceIn(-10, 10) * 1000L)
            "speed" -> c.changeSpeed(playSpeeds.getOrNull(param) ?: throw RemoteError("无效倍速"))
            "volume" -> {
                if (msg.has("mute")) muted = msg.getBoolean("mute") else {
                    volume = if (msg.has("step")) (volume + msg.getInt("step").coerceIn(-5, 5)).coerceIn(0, 100)
                        else param.coerceIn(0, 100)
                    muted = false
                }
                applyVolume(c)
            }
            "episodes" -> return json("items" to c.choice.track.episodes.array { it.label.display() })
            "episode" -> {
                requireRemote(!c.searching && param in c.choice.track.episodes.indices, "剧集不可用")
                val next = c.choice.copy(index = param)
                val copy = vm.offline.entries.value.playbackCopy(next)
                requireRemote(copy?.playable != false && (!c.initial.downloadsOnly || copy != null), "本地副本尚不可播放")
                if (param != c.choice.index) c.choose(next, false)
            }
            "sources" -> {
                requireRemote(c.canSwitch, "本地播放不支持换源")
                val base = c.choice
                val films = mutableListOf<tv.arclight.data.Film>()
                withTimeoutOrNull(10_000) { vm.alternatives(base, false).take(15).toList(films) }
                checkCurrent()
                val options = Matching.candidates(base, films, emptySet()).take(64)
                catalog.switching = base to options
                return json("items" to options.array { option ->
                    listOf(option.caption, vm.inspector.known(option).lineLabel(option.track.name))
                        .filter(String::isNotBlank).joinToString(" · ").display()
                })
            }
            "switch" -> {
                val choices = catalog.switching?.takeIf { c.canSwitch && it.first === c.choice }
                val next = choices?.second?.getOrNull(param) ?: throw RemoteError("请重新选择线路")
                requireRemote(vm.offline.entries.value.playbackCopy(next)?.playable != false, "下载未达到播放条件")
                c.choose(next, true)
            }
            "tracks" -> return tracks(c)
            "track" -> {
                val type = trackTypes[msg.getString("type")] ?: throw RemoteError("不支持的轨道")
                val option = c.tracks.optionsFor(type).getOrNull(param)
                requireRemote(param == -1 || option != null, "可用轨道已改变")
                c.selectTrack(type, option?.group, option?.index ?: -1)
            }
            "crop" -> c.crop = msg.getBoolean("enabled")
            "skip" -> c.automaticSkip(msg.getBoolean("enabled"))
            "mark" -> c.mark(if (msg.getBoolean("intro")) SkipPart.INTRO else SkipPart.CREDITS, msg.optBoolean("clear"))
            "seriesFirst" -> {
                requireRemote(c.choice.track.episodes.size > 1, "当前影片没有其他剧集")
                c.seriesFirst = msg.getBoolean("enabled")
            }
            "timer" -> vm.remote.plan.timer(msg.getInt("minutes"))
            "exit" -> vm.leavePlayer()
            else -> throw RemoteError("未知的播放操作")
        }
        return json("ok" to true)
    }
}
