package relay.app

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaCodecList
import android.net.TrafficStats
import android.os.Build
import android.os.Debug
import android.os.Process
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.CodecSpecificDataUtil
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.ffmpeg.FfmpegLibrary
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import relay.core.PieceMap
import relay.core.RebufferStats
import relay.core.ReceiveRate
import relay.core.StartupProbe
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Read cursor belongs to the loader, not necessarily the currently displayed frame. */
class ReadHead { @Volatile var position = -1L }

@OptIn(UnstableApi::class)
class PlaybackDiagnostics(context: Context, private val map: PieceMap, val head: ReadHead, private val reader: TdRangeReader, private val preferFfmpeg: Boolean, private val startup: StartupProbe) : AnalyticsListener, Player.Listener, AutoCloseable {
    private val dir = File(context.filesDir, "tdlib/files")
    private val audioManager = context.getSystemService(AudioManager::class.java)
    // The FfmpegAudioRenderer checks availability through the same library loader.
    private val ffmpegVersion by lazy { runCatching { FfmpegLibrary.getVersion() }.getOrNull() }
    private var audioDecoder = "—"
    private var audioInitMs: Long? = null
    private var audioAdvancingMs: Long? = null
    private var audioError: String? = null
    private val rate = ReceiveRate()
    private val stalls = RebufferStats()
    private val worker = Executors.newSingleThreadScheduledExecutor()
    private var decoder = "—"
    private var decoderKind = "unknown"
    private var dropped = 0L
    private val started = startup.startedAtMs
    private val rxBaseline = runCatching { TrafficStats.getUidRxBytes(Process.myUid()) }.getOrDefault(-1L)
    private var rxAtFrame: Long? = null
    private var prepareMs: Long? = null
    private var tracksMs: Long? = null
    private var videoInitAtMs: Long? = null
    private var audioInitAtMs: Long? = null
    private var readyMs: Long? = null
    private var readyBufferedMs: Long? = null
    private var playingMs: Long? = null
    private var firstFrameMs: Long? = null
    private fun sinceStart(): Long = startup.elapsed(SystemClock.elapsedRealtime())
    fun markPrepare() { if (prepareMs == null) prepareMs = sinceStart() }
    override fun onTracksChanged(tracks: Tracks) {
        if (tracksMs == null && tracks.groups.isNotEmpty()) tracksMs = sinceStart()
    }
    override fun onIsPlayingChanged(isPlaying: Boolean) {
        if (isPlaying && playingMs == null) playingMs = sinceStart()
    }
    private var pendingSeekAt: Long? = null
    private var lastSeekMs: Long? = null
    private var seekCount = 0
    override fun onRenderedFirstFrame(eventTime: AnalyticsListener.EventTime, output: Any, renderTimeMs: Long) {
        if (firstFrameMs == null) {
            firstFrameMs = sinceStart()
            val snap = startup.finish()
            val rx = runCatching { TrafficStats.getUidRxBytes(Process.myUid()) }.getOrDefault(-1L)
            rxAtFrame = (rx - rxBaseline).takeIf { rxBaseline >= 0 && rx >= rxBaseline }
            android.util.Log.i("RelayTiming", "first_frame_ms=$firstFrameMs mode=${reader.cacheMode} cache_wait_ms=${reader.cacheWaitMs} ranges=${reader.rangeRequests} recycles=${reader.recycleCount}")
            android.util.Log.i("RelayTiming", "startup_io prepare_ms=$prepareMs open_ms=${snap.firstOpenMs} byte_ms=${snap.firstByteMs} tracks_ms=$tracksMs vdec_ms=$videoInitAtMs adec_ms=$audioInitAtMs ready_ms=$readyMs playing_ms=$playingMs read_bytes=${snap.bytesRead} uid_rx_bytes=$rxAtFrame opens=${snap.opens} get_file=${snap.getFileCount}/${snap.getFileMs}")
            snap.ranges.forEach { range ->
                android.util.Log.i("RelayTiming", "startup_range=${range.id} offset=${range.offset} sent_ms=${range.sentMs} ack_ms=${range.ackMs} data_ms=${range.firstDataMs}")
            }
        }
    }
    @Volatile var visible = false
    @Volatile private var sample = Sample()
    private var lastDiskMs = -1L
    private data class Sample(val pss: Long? = null, val peak: Long? = null,
        val rx: ReceiveRate.Sample = ReceiveRate.Sample(null, null), val disk: Long? = null, val outputs: String = "—")
    init {
        worker.scheduleWithFixedDelay({
            // No TDLib requests, no new media buffers, and no work on the playback/UI thread.
            val now = SystemClock.elapsedRealtime()
            val pss = runCatching { Debug.getPss().takeIf { it > 0 } }.getOrNull()
            val rx = rate.sample(runCatching { TrafficStats.getUidRxBytes(Process.myUid()) }.getOrDefault(-1L), now)
            val previous = sample
            var disk = previous.disk
            if (visible && (lastDiskMs < 0 || now - lastDiskMs >= 10000)) {
                disk = runCatching { allocatedBytes(dir) }.getOrNull()
                lastDiskMs = SystemClock.elapsedRealtime()
            }
            val outputs = if (visible) runCatching {
                audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)?.map { outputLabel(it.type) }
                    ?.distinct()?.take(5)?.joinToString(", ")?.ifBlank { "none reported" } ?: "—"
            }.getOrDefault("—") else previous.outputs
            sample = Sample(pss, if (pss == null) previous.peak else maxOf(pss, previous.peak ?: 0L), rx, disk, outputs)
        }, 0, 2, TimeUnit.SECONDS)
    }
    override fun onVideoDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
        if (videoInitAtMs == null) videoInitAtMs = sinceStart()
        decoder = decoderName
        decoderKind = if (Build.VERSION.SDK_INT >= 29) runCatching {
            val info = MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos.firstOrNull { it.name == decoderName }
            when { info == null -> "unknown"; info.isHardwareAccelerated -> "HW"; info.isSoftwareOnly -> "SW"; else -> "unknown" }
        }.getOrDefault("unknown") else "unknown (API <29)"
    }
    override fun onVideoDecoderReleased(eventTime: AnalyticsListener.EventTime, decoderName: String) {
        if (decoder == decoderName) { decoder = "—"; decoderKind = "unknown" }
    }
    override fun onAudioDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
        if (audioInitAtMs == null) audioInitAtMs = sinceStart()
        audioDecoder = decoderName
        audioInitMs = initializationDurationMs
    }
    override fun onAudioDecoderReleased(eventTime: AnalyticsListener.EventTime, decoderName: String) {
        if (audioDecoder == decoderName) { audioDecoder = "—"; audioInitMs = null }
    }
    override fun onAudioPositionAdvancing(eventTime: AnalyticsListener.EventTime, playoutStartSystemTimeMs: Long) {
        if (audioAdvancingMs == null) audioAdvancingMs = (SystemClock.elapsedRealtime() - started).coerceAtLeast(0)
    }
    override fun onAudioSinkError(eventTime: AnalyticsListener.EventTime, audioSinkError: Exception) {
        audioError = "sink: ${audioSinkError.javaClass.simpleName}"
    }
    override fun onAudioCodecError(eventTime: AnalyticsListener.EventTime, audioCodecError: Exception) {
        audioError = "codec: ${audioCodecError.javaClass.simpleName}"
    }
    override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) { dropped += droppedFrames.toLong() }
    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
        if (reason == Player.DISCONTINUITY_REASON_SEEK || reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT) stalls.seek(SystemClock.elapsedRealtime())
        if (reason == Player.DISCONTINUITY_REASON_SEEK) pendingSeekAt = SystemClock.elapsedRealtime()
    }
    override fun onEvents(player: Player, events: Player.Events) {
        if (player.playbackState == Player.STATE_READY && readyMs == null) {
            readyMs = sinceStart()
            readyBufferedMs = player.totalBufferedDuration
            android.util.Log.i("RelayTiming", "startup_ready_ms=$readyMs ready_buffer_ms=$readyBufferedMs")
        }
        if (player.playbackState == Player.STATE_READY) pendingSeekAt?.let { start ->
            lastSeekMs = (SystemClock.elapsedRealtime() - start).coerceAtLeast(0); seekCount++; pendingSeekAt = null
            android.util.Log.i("RelayTiming", "seek_ready_ms=$lastSeekMs count=$seekCount mode=${reader.cacheMode} cache_wait_ms=${reader.cacheWaitMs} ranges=${reader.rangeRequests} recycles=${reader.recycleCount}")
        }
        stalls.update(SystemClock.elapsedRealtime(), player.isPlaying, player.playbackState == Player.STATE_BUFFERING,
            player.playbackState == Player.STATE_READY, player.playWhenReady && player.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE)
    }
    fun text(p: ExoPlayer, name: String, readerStatus: String): String {
        val s = sample; val v = p.videoFormat; val a = p.audioFormat
        val duration = p.duration
        val totalMbps = if (duration > 0 && duration != C.TIME_UNSET) map.size * 0.008 / duration else null
        val position = head.position
        val part = if (position in 0 until map.size) map.locate(position).index + 1 else null
        val state = when (p.playbackState) { Player.STATE_BUFFERING -> "buffering"; Player.STATE_READY -> if (p.isPlaying) "playing" else "paused"; Player.STATE_ENDED -> "ended"; else -> "idle" }
        val now = SystemClock.elapsedRealtime()
        return buildString {
            appendLine("Media3 / $name")
            appendLine("${p.videoSize.width}x${p.videoSize.height} · ${v?.frameRate?.takeIf { it > 0 }?.let { f(it.toDouble()) } ?: "—"} fps · ${v?.sampleMimeType ?: "—"}")
            appendLine("Profile ${profile(v)} · video ${bitrate(v)}")
            appendLine("Decoder $decoder [$decoderKind] · dropped $dropped")
            appendLine("Audio ${a?.sampleMimeType ?: "—"} · ${a?.sampleRate?.takeIf { it > 0 } ?: "—"} Hz · ${a?.channelCount?.takeIf { it > 0 } ?: "—"} ch · ${bitrate(a)}")
            appendLine("Audio dec $audioDecoder · init ${audioInitMs?.let { "$it ms" } ?: "—"} · advancing ${audioAdvancingMs?.let { "$it ms" } ?: "—"}")
            appendLine("FFmpeg ${ffmpegVersion ?: "unavailable"} · ${if (preferFfmpeg) "preferred" else "fallback"}")
            val groups = p.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
            val total = groups.sumOf { it.length }
            val selected = groups.sumOf { group -> (0 until group.length).count { group.isTrackSelected(it) } }
            appendLine("Audio tracks $selected/$total selected · outputs: ${s.outputs}")
            var shown = 0
            loop@ for (group in groups) for (i in 0 until group.length) {
                if (shown >= 3) break@loop
                val format = group.getTrackFormat(i)
                val mime = format.sampleMimeType ?: "—"
                val mark = if (group.isTrackSelected(i)) "*" else "-"
                shown++
                appendLine("  $mark $shown $mime · ${format.channelCount.takeIf { it > 0 } ?: "—"} ch · ${supportLabel(group.getTrackSupport(i))}")
            }
            if (total > shown) appendLine("  +${total - shown} tracks")
            audioError?.let { appendLine("Audio error $it") }
            appendLine("PSS ${s.pss?.div(1024) ?: "—"} / peak ${s.peak?.div(1024) ?: "—"} MiB")
            appendLine("RX app ${f(s.rx.currentMbps)} / avg ${f(s.rx.averageMbps)} Mbps")
            appendLine("Part (read) ${part ?: "—"}/${map.pieces.size} · ${map.size / 1000000} MB · avg file ${f(totalMbps)} Mbps")
            appendLine(readerStatus)
            appendLine("First frame ${firstFrameMs?.let { "$it ms" } ?: "—"} · seek ready ${lastSeekMs?.let { "$it ms" } ?: "—"} ($seekCount)")
            val start = startup.snapshot()
            appendLine("Start ms: prep ${ms(prepareMs)} · open ${ms(start.firstOpenMs)} · byte ${ms(start.firstByteMs)} · tracks ${ms(tracksMs)}")
            appendLine("At ms: Vdec ${ms(videoInitAtMs)} · Adec ${ms(audioInitAtMs)} · ready ${ms(readyMs)} · play ${ms(playingMs)}")
            appendLine("Start read ${start.bytesRead / 1024} KiB · RX ${rxAtFrame?.let { (it / 1024).toString() } ?: "—"} KiB · ready buf ${ms(readyBufferedMs)} ms")
            appendLine("Start I/O: opens ${start.opens} · GetFile ${start.getFileCount}/${start.getFileMs}ms · ranges ${start.rangeCount}")
            if (start.ranges.isNotEmpty()) {
                appendLine("R ack/data ms: " + start.ranges.joinToString(" · ") { range ->
                    "${range.id}:${ms(range.ackMs?.minus(range.sentMs))}/${ms(range.firstDataMs?.minus(range.sentMs))}"
                })
            }
            appendLine("Cache ${reader.cacheMode} · ranges ${reader.rangeRequests} · recycle ${reader.recycleCount} · cache wait ${reader.cacheWaitMs} ms")
            appendLine("TDLib files (allocated) ${s.disk?.div(1048576) ?: "—"} MiB")
            appendLine("Buffer ${f(p.totalBufferedDuration / 1000.0)} s · $state")
            append("Stalls ${stalls.count} · ${f(stalls.totalMs(now) / 1000.0)} s${if (stalls.active) " (active)" else ""}")
        }
    }
    companion object {
        var lastSummary: String? = null
            private set
    }
    override fun close() {
        worker.shutdownNow()
        val end = sample
        lastSummary = buildString {
            appendLine("First frame ${ms(firstFrameMs)} ms")
            appendLine("Stalls ${stalls.count} · ${stalls.totalMs(SystemClock.elapsedRealtime())} ms")
            appendLine("Average app RX ${f(end.rx.averageMbps)} Mbps")
            appendLine("Dropped frames $dropped · peak PSS ${end.peak?.div(1024) ?: "—"} MiB")
            appendLine("Video $decoder")
            append("Audio $audioDecoder")
        }
    }
    private fun supportLabel(support: Int): String = when (support) {
        C.FORMAT_HANDLED -> "supported"
        C.FORMAT_EXCEEDS_CAPABILITIES -> "exceeds capabilities"
        C.FORMAT_UNSUPPORTED_DRM -> "DRM unsupported"
        C.FORMAT_UNSUPPORTED_SUBTYPE -> "codec unsupported"
        C.FORMAT_UNSUPPORTED_TYPE -> "type unsupported"
        else -> "unknown ($support)"
    }
    // These are enumerated AVAILABLE outputs, not the actual routed AudioTrack.
    private fun outputLabel(type: Int): String = when (type) {
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "speaker"
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "earpiece"
        AudioDeviceInfo.TYPE_HDMI -> "HDMI"
        AudioDeviceInfo.TYPE_HDMI_ARC -> "HDMI ARC"
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "wired"
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth"
        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY -> "USB"
        else -> "type $type"
    }
    private fun ms(value: Long?): String = value?.toString() ?: "—"
    private fun f(n: Double?): String = n?.let { String.format(Locale.US, "%.1f", it) } ?: "—"
    private fun bitrate(format: Format?): String = format?.averageBitrate?.takeIf { it > 0 }?.let { "${f(it / 1000000.0)} Mbps" } ?: "—"
    private fun profile(format: Format?): String {
        if (format == null) return "—"
        val p = runCatching { CodecSpecificDataUtil.getCodecProfileAndLevel(format) }.getOrNull()?.first
        val known = when (format.sampleMimeType) {
            "video/avc" -> when (p) { CodecProfileLevel.AVCProfileBaseline -> "Baseline"; CodecProfileLevel.AVCProfileMain -> "Main"; CodecProfileLevel.AVCProfileHigh -> "High"; CodecProfileLevel.AVCProfileHigh10 -> "High 10"; else -> null }
            "video/hevc" -> when (p) { CodecProfileLevel.HEVCProfileMain -> "Main"; CodecProfileLevel.HEVCProfileMain10 -> "Main 10"; else -> null }
            else -> null
        }
        return known ?: format.codecs ?: p?.let { "ID $it" } ?: "—"
    }
    /** Linux st_blocks is counted in 512-byte units, not st_blksize. Do not follow symlinks.
     * Includes all TDLib files (complete and partial), not the separate database directory.
     * Files may change during traversal; this is a point-in-time approximation. */
    private fun allocatedBytes(root: File): Long {
        if (!root.exists()) return 0L
        var total = 0L
        val linked = HashSet<Pair<Long, Long>>()
        val pending = ArrayDeque<File>(); pending.add(root)
        while (pending.isNotEmpty()) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            val file = pending.removeLast()
            val st = try { Os.lstat(file.absolutePath) } catch (e: android.system.ErrnoException) {
                if (e.errno == OsConstants.ENOENT) continue else throw e
            }
            if (OsConstants.S_ISDIR(st.st_mode)) {
                val children = file.listFiles() ?: if (!file.exists()) continue else error("Cannot list TDLib files")
                children.forEach { pending.add(it) }
            } else if (OsConstants.S_ISREG(st.st_mode)) {
                if (st.st_nlink <= 1 || linked.add(st.st_dev to st.st_ino)) total += st.st_blocks * 512L
            }
        }
        return total
    }
}
