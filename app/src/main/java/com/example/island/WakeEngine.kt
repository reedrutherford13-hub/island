package com.example.island

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.os.Process
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs
import kotlin.math.sqrt

// one detection, for the test screen and the debug log
data class WakeHit(val keyword: String, val at: Long, val wall: Long, val threshold: Float, val boost: Float)

// The on-device wake word listener. One microphone stream that never stops while the screen is on,
// so there are no deaf gaps. Audio stays on the phone: it only goes to the keyword spotter and,
// right after the wake word, to the speech recognizer.
object WakeEngine {
    const val RATE = 16000
    private const val CHUNK = 1600 // 100 ms
    private const val RING = RATE * 3 / 2 // 1.5 s of audio kept

    @Volatile var running = false
        private set
    @Volatile var micSilent = false
        private set
    @Volatile var level = 0f
        private set
    @Volatile var effects = ""
        private set
    @Volatile var lastError = ""
        private set
    @Volatile private var holds = 0
    @Volatile private var restartWanted = false

    // detections arrive on the audio thread
    val listeners = CopyOnWriteArrayList<(WakeHit) -> Unit>()
    // raw audio, for piping into the speech recognizer right after the wake word
    val sinks = CopyOnWriteArrayList<(ShortArray, Int) -> Unit>()
    val hits = ArrayList<WakeHit>()

    private val ring = ShortArray(RING)
    private var ringPos = 0
    private var ringFilled = 0
    private val ringLock = Any()
    private var thread: Thread? = null
    private var spotter: KeywordSpotter? = null
    private var stream: OnlineStream? = null
    private var lastHitAt = 0L
    private var app: Context? = null

    fun available(c: Context): Boolean = Build.SUPPORTED_ABIS.contains("arm64-v8a") && Packs.installed(c, Packs.HEARING)

    // 0..100 from the slider. Higher hears you more easily but may wake by mistake more often.
    fun sensitivity(c: Context): Int = c.getSharedPreferences("orb", Context.MODE_PRIVATE).getInt("kws_sens", 50)

    fun threshold(s: Int): Float = 0.40f - 0.30f * (s / 100f)
    fun boost(s: Int): Float = 1.0f + 2.0f * (s / 100f)

    fun start(c: Context): Boolean {
        if (running) return true
        app = c.applicationContext
        if (!available(c)) {
            lastError = "Hearing pack not downloaded"
            return false
        }
        if (!build(c)) return false
        running = true
        micSilent = false
        val t = Thread({ loop() }, "jarvis-wake")
        thread = t
        t.start()
        return true
    }

    fun stop() {
        running = false
        thread?.join(800)
        thread = null
        try {
            stream?.release()
        } catch (e: Exception) {
        }
        try {
            spotter?.release()
        } catch (e: Exception) {
        }
        stream = null
        spotter = null
        level = 0f
    }

    // the sensitivity changed: rebuild the spotter with the new numbers without dropping the mic
    fun reconfigure(c: Context) {
        if (running) restartWanted = true
    }

    // let someone else (the phone's speech recognizer) have the microphone for a while
    fun holdMic(on: Boolean) {
        synchronized(this) { holds = (holds + if (on) 1 else -1).coerceAtLeast(0) }
    }

    private fun build(c: Context): Boolean {
        return try {
            val p = Packs.HEARING
            val s = sensitivity(c)
            val thr = threshold(s)
            val bst = boost(s)
            // tokens for the model's word pieces: "JARVIS" is ▁JA R VI S
            val kw = File(Packs.dir(c, p), "keywords.txt")
            kw.writeText(
                "\u2581JA R VI S :$bst #$thr @JARVIS\n" +
                    "\u2581HE Y \u2581JA R VI S :$bst #$thr @HEY_JARVIS\n"
            )
            val cfg = KeywordSpotterConfig(
                featConfig = FeatureConfig(sampleRate = RATE, featureDim = 80),
                modelConfig = OnlineModelConfig(
                    transducer = OnlineTransducerModelConfig(
                        encoder = Packs.file(c, p, p.keep[0]).absolutePath,
                        decoder = Packs.file(c, p, p.keep[1]).absolutePath,
                        joiner = Packs.file(c, p, p.keep[2]).absolutePath,
                    ),
                    tokens = Packs.file(c, p, "tokens.txt").absolutePath,
                    numThreads = 1,
                    provider = "cpu",
                    modelType = "zipformer2",
                ),
                maxActivePaths = 4,
                keywordsFile = kw.absolutePath,
                keywordsScore = bst,
                keywordsThreshold = thr,
                numTrailingBlanks = 1,
            )
            val sp = KeywordSpotter(null, cfg)
            try {
                stream?.release()
                spotter?.release()
            } catch (e: Exception) {
            }
            spotter = sp
            stream = sp.createStream()
            lastError = ""
            true
        } catch (e: Throwable) {
            lastError = "Engine failed to load: " + (e.message ?: e.javaClass.simpleName)
            false
        }
    }

    @SuppressLint("MissingPermission")
    private fun openMic(): AudioRecord? {
        val ctx = app ?: return null
        val prefs = ctx.getSharedPreferences("orb", Context.MODE_PRIVATE)
        val source = if (prefs.getBoolean("mic_call_mode", false)) MediaRecorder.AudioSource.VOICE_COMMUNICATION
        else MediaRecorder.AudioSource.VOICE_RECOGNITION
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = try {
            AudioRecord(source, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, CHUNK * 2 * 4))
        } catch (e: Exception) {
            lastError = "Mic: " + e.message
            return null
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            lastError = "Mic would not open"
            return null
        }
        val on = ArrayList<String>()
        val id = rec.audioSessionId
        // echo cancelling stops him hearing his own voice and the phone's music; noise suppression helps with the TV
        if (prefs.getBoolean("mic_aec", true) && AcousticEchoCanceler.isAvailable()) {
            try {
                AcousticEchoCanceler.create(id)?.let { it.enabled = true; on.add("echo cancel") }
            } catch (e: Exception) {
            }
        }
        if (prefs.getBoolean("mic_ns", true) && NoiseSuppressor.isAvailable()) {
            try {
                NoiseSuppressor.create(id)?.let { it.enabled = true; on.add("noise suppression") }
            } catch (e: Exception) {
            }
        }
        if (prefs.getBoolean("mic_agc", false) && AutomaticGainControl.isAvailable()) {
            try {
                AutomaticGainControl.create(id)?.let { it.enabled = true; on.add("auto gain") }
            } catch (e: Exception) {
            }
        }
        effects = (if (source == MediaRecorder.AudioSource.VOICE_COMMUNICATION) "call mic" else "voice mic") +
            if (on.isEmpty()) ", no effects available" else ", " + on.joinToString(", ")
        return rec
    }

    private fun loop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val buf = ShortArray(CHUNK)
        val f = FloatArray(CHUNK)
        var rec: AudioRecord? = null
        var silentSince = 0L
        try {
            while (running) {
                if (holds > 0) {
                    // someone else is using the mic: let go of it until they're done
                    rec?.let { r -> try { r.stop() } catch (e: Exception) {}; r.release() }
                    rec = null
                    level = 0f
                    Thread.sleep(60)
                    continue
                }
                if (restartWanted) {
                    restartWanted = false
                    app?.let { build(it) }
                    // reopen the mic too, so echo cancel / noise / call-mic changes apply
                    rec?.let { r -> try { r.stop() } catch (e: Exception) {}; r.release() }
                    rec = null
                    continue
                }
                if (rec == null) {
                    rec = openMic()
                    if (rec == null) {
                        Thread.sleep(1500)
                        continue
                    }
                    rec.startRecording()
                    silentSince = 0L
                }
                val n = rec.read(buf, 0, CHUNK)
                if (n <= 0) {
                    Thread.sleep(20)
                    continue
                }
                val now = Timing.now()
                var peak = 0
                var sum = 0.0
                for (i in 0 until n) {
                    val v = buf[i].toInt()
                    if (abs(v) > peak) peak = abs(v)
                    sum += v.toDouble() * v
                    f[i] = v / 32768f
                }
                level = (sqrt(sum / n) / 3000.0).toFloat().coerceIn(0f, 1f)
                // Android gives an app pure silence when its mic was started from the background.
                // A real room is never exactly zero, so this flags that problem.
                if (peak == 0) {
                    if (silentSince == 0L) silentSince = now
                    if (now - silentSince > 4000L) micSilent = true
                } else {
                    silentSince = 0L
                    micSilent = false
                }
                synchronized(ringLock) {
                    for (i in 0 until n) {
                        ring[ringPos] = buf[i]
                        ringPos = (ringPos + 1) % RING
                    }
                    ringFilled = minOf(RING, ringFilled + n)
                }
                for (s in sinks) {
                    try {
                        s(buf, n)
                    } catch (e: Exception) {
                    }
                }
                val sp = spotter ?: continue
                val st = stream ?: continue
                st.acceptWaveform(if (n == CHUNK) f else f.copyOf(n), RATE)
                while (sp.isReady(st)) {
                    sp.decode(st)
                    val r = sp.getResult(st)
                    if (r.keyword.isNotBlank()) {
                        sp.reset(st)
                        if (now - lastHitAt < 1200L) continue
                        lastHitAt = now
                        val s = app?.let { sensitivity(it) } ?: 50
                        val hit = WakeHit(r.keyword, now, System.currentTimeMillis(), threshold(s), boost(s))
                        synchronized(hits) {
                            hits.add(0, hit)
                            while (hits.size > 30) hits.removeAt(hits.size - 1)
                        }
                        for (l in listeners) {
                            try {
                                l(hit)
                            } catch (e: Exception) {
                            }
                        }
                    }
                }
            }
        } catch (e: Throwable) {
            lastError = "Listener stopped: " + (e.message ?: e.javaClass.simpleName)
        } finally {
            rec?.let { r -> try { r.stop() } catch (e: Exception) {}; r.release() }
            running = false
            level = 0f
        }
    }

    // the last ms of audio, oldest first
    fun recent(ms: Int): ShortArray = synchronized(ringLock) {
        val want = minOf(ringFilled, RATE * ms / 1000)
        val out = ShortArray(want)
        var p = (ringPos - want + RING) % RING
        for (i in 0 until want) {
            out[i] = ring[p]
            p = (p + 1) % RING
        }
        out
    }

    fun status(c: Context): String {
        val sb = StringBuilder()
        sb.append("Wake listener: ")
        sb.append(
            when {
                !Packs.installed(c, Packs.HEARING) -> "basic (hearing pack not downloaded)"
                running && micSilent -> "running, but the mic is silent (see Powers)"
                running -> "on-device engine running"
                else -> "on-device engine ready, not running"
            }
        )
        if (effects.isNotBlank()) sb.append("\nMic: ").append(effects)
        sb.append("\nSensitivity: ").append(sensitivity(c))
        if (lastError.isNotBlank()) sb.append("\nLast problem: ").append(lastError)
        return sb.toString()
    }
}
