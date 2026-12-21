package com.example.island

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

// a downloadable add-on: models that make Jarvis better but would make the APK huge
data class Pack(
    val id: String,
    val title: String,
    val what: String,
    val license: String,
    val url: String,
    val sha256: String,
    val bytes: Long,
    val dir: String,
    val keep: List<String>, // the only files taken out of the archive, by file name
)

// Downloads packs inside the app: Wi-Fi only unless you allow mobile data, pause and resume,
// checked against a pinned SHA-256, unpacked into app storage that survives updates.
object Packs {
    val HEARING = Pack(
        id = "hearing-kws-1",
        title = "Hearing pack: wake word",
        what = "On-device listener for \u201CJarvis\u201D and \u201CHey Jarvis\u201D. Hears his name without gaps and never sends audio anywhere.",
        license = "sherpa-onnx keyword spotter (zipformer, GigaSpeech), Apache 2.0",
        url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/kws-models/sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01.tar.bz2",
        sha256 = "f170013b4716e41b62b9bfd809687c207cef798ef9bc6534d524e17af9b6561a",
        bytes = 17626723L,
        dir = "kws-gigaspeech-3.3m",
        keep = listOf(
            "encoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx",
            "decoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx",
            "joiner-epoch-12-avg-2-chunk-16-left-64.int8.onnx",
            "tokens.txt"
        )
    )

    val ALL = listOf(HEARING)

    // progress of downloads in this run: id -> (done bytes, total bytes)
    val progress = HashMap<String, Pair<Long, Long>>()
    val running = HashSet<String>()
    private val pauseWanted = HashSet<String>()

    fun root(c: Context) = File(c.filesDir, "packs")
    fun dir(c: Context, p: Pack) = File(root(c), p.dir)
    private fun part(c: Context, p: Pack) = File(root(c), ".dl/" + p.id + ".part")
    private fun marker(c: Context, p: Pack) = File(dir(c, p), ".installed-" + p.id)

    fun installed(c: Context, p: Pack): Boolean = marker(c, p).exists() && p.keep.all { File(dir(c, p), it).exists() }

    fun file(c: Context, p: Pack, name: String) = File(dir(c, p), name)

    fun sizeOnDisk(c: Context, p: Pack): Long = dir(c, p).listFiles()?.sumOf { it.length() } ?: 0L

    fun partialBytes(c: Context, p: Pack): Long = part(c, p).let { if (it.exists()) it.length() else 0L }

    fun delete(c: Context, p: Pack) {
        dir(c, p).deleteRecursively()
        part(c, p).delete()
    }

    fun onUnmetered(c: Context): Boolean = try {
        val cm = c.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    } catch (e: Exception) {
        false
    }

    fun pause(p: Pack) = synchronized(pauseWanted) { pauseWanted.add(p.id) }

    // runs on its own thread. onDone gets null when finished, or a sentence saying what went wrong.
    fun download(c: Context, p: Pack, allowMobile: Boolean, onProgress: (Long, Long) -> Unit, onDone: (String?) -> Unit) {
        synchronized(running) {
            if (p.id in running) return
            running.add(p.id)
        }
        synchronized(pauseWanted) { pauseWanted.remove(p.id) }
        Thread {
            val err = try {
                fetch(c.applicationContext, p, allowMobile, onProgress)
            } catch (e: Exception) {
                "Download failed: " + (e.message ?: e.javaClass.simpleName)
            }
            synchronized(running) { running.remove(p.id) }
            onDone(err)
        }.start()
    }

    private fun fetch(c: Context, p: Pack, allowMobile: Boolean, onProgress: (Long, Long) -> Unit): String? {
        if (!allowMobile && !onUnmetered(c)) return "Waiting for Wi-Fi. Turn on \u201CUse mobile data\u201D to download now."
        val tmp = part(c, p)
        tmp.parentFile?.mkdirs()
        var have = if (tmp.exists()) tmp.length() else 0L
        if (have > p.bytes) {
            tmp.delete()
            have = 0L
        }
        if (have < p.bytes) {
            val conn = URL(p.url).openConnection() as HttpURLConnection
            conn.connectTimeout = 15000
            conn.readTimeout = 30000
            conn.instanceFollowRedirects = true
            if (have > 0) conn.setRequestProperty("Range", "bytes=$have-")
            val code = conn.responseCode
            val append = code == 206
            if (code != 200 && code != 206) return "The download server said $code."
            if (!append) have = 0L
            conn.inputStream.use { input ->
                FileOutputStream(tmp, append).use { out ->
                    val buf = ByteArray(64 * 1024)
                    var last = 0L
                    while (true) {
                        if (synchronized(pauseWanted) { p.id in pauseWanted }) return "Paused."
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        have += n
                        if (have - last > 256 * 1024) {
                            last = have
                            progress[p.id] = Pair(have, p.bytes)
                            onProgress(have, p.bytes)
                        }
                    }
                }
            }
        }
        progress[p.id] = Pair(have, p.bytes)
        onProgress(have, p.bytes)
        // check it is exactly the file we expect
        if (sha256(tmp) != p.sha256) {
            tmp.delete()
            return "The download was damaged, so I deleted it. Try again."
        }
        unpack(c, p, tmp)
        tmp.delete()
        return null
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(f).use { s ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = s.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun unpack(c: Context, p: Pack, archive: File) {
        val staging = File(root(c), ".staging-" + p.id)
        staging.deleteRecursively()
        staging.mkdirs()
        TarArchiveInputStream(BZip2CompressorInputStream(BufferedInputStream(FileInputStream(archive)))).use { tar ->
            while (true) {
                val e = tar.nextEntry ?: break
                if (e.isDirectory) continue
                // only known file names, written flat: nothing in the archive can choose where it lands
                val name = e.name.substringAfterLast('/')
                if (name !in p.keep) continue
                FileOutputStream(File(staging, name)).use { out -> tar.copyTo(out) }
            }
        }
        if (!p.keep.all { File(staging, it).exists() }) {
            staging.deleteRecursively()
            throw IllegalStateException("the pack was missing files")
        }
        File(staging, ".installed-" + p.id).writeText(System.currentTimeMillis().toString())
        val d = dir(c, p)
        d.deleteRecursively()
        if (!staging.renameTo(d)) throw IllegalStateException("couldn't move the pack into place")
    }
}
