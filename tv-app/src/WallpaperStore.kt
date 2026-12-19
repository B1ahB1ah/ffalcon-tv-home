package dev.ffalcon.home.probe

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.system.Os
import org.json.JSONArray
import org.json.JSONObject
import java.io.*
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

/** All disk/network work runs on the photo executor. WebView can only open published previews. */
class WallpaperStore(files: File) {
    companion object {
        @JvmField @Volatile var health = "idle"
        private val lock = Any() // serializes activity recreation as well
        private const val API = "https://wallhaven.cc/api/v1/search?categories=100&purity=100&sorting=favorites&order=desc&atleast=3840x2160&ratios=16x9&q=sci-fi"
        private const val MAX = 4_000_000L
        private const val BUDGET = 60_000_000L
        private const val COUNT = 6
        private const val INTERVAL = 6 * 60 * 60 * 1000L
        private val SOURCE = Regex("[a-z0-9]{6}")
        private val HASH = Regex("[a-f0-9]{64}")
    }
    private val dir = File(files, "walls")
    private val staging = File(dir, ".next")
    private val marker = File(dir, ".checked")
    @Volatile var list = "[]"
        private set
    @Volatile private var allowed = emptyMap<String, File>()

    fun open(id: String): FileInputStream = requireNotNull(allowed[id]).inputStream()

    private fun bytes(): Long = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    private fun bounds(file: File, width: Int, height: Int): Boolean {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, opts)
        return opts.outMimeType == "image/jpeg" && opts.outWidth == width && opts.outHeight == height
    }

    private fun digest(file: File): String {
        val hash = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(16384)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                hash.update(buf, 0, n)
            }
        }
        return java.math.BigInteger(1, hash.digest()).toString(16).padStart(64, '0')
    }

    private fun validView(file: File, limit: Long) =
        HASH.matches(file.name) && file.length() in 1..limit &&
            bounds(file,1920,1080) && digest(file) == file.name

    private data class Entry(val folder: File, val view: File)
    private fun load(): MutableList<Entry> {
        val result = mutableListOf<Entry>()
        for (folder in dir.listFiles().orEmpty().sortedByDescending { it.lastModified() }) {
            if (!folder.isDirectory || !SOURCE.matches(folder.name)) continue
            val original = File(folder, "original.jpg")
            val view = folder.listFiles().orEmpty().firstOrNull { HASH.matches(it.name) }
            if (view != null && original.length() in 1..MAX && bounds(original,3840,2160) &&
                validView(view, MAX)) result.add(Entry(folder,view))
        }
        return result
    }

    private fun publish(entries: List<Entry>, state: String): String {
        val views = entries.take(COUNT).map { it.view }.toMutableList()
        // V7.1 SHA-named 1080p files stay usable even before the first successful sync.
        if (views.size < 2) views.addAll(dir.listFiles().orEmpty()
            .filter { it.isFile && validView(it,600000) }.take(COUNT-views.size))
        allowed = views.associateBy { it.name }
        list = JSONArray(allowed.keys).toString()
        health = "$state 4k=${entries.size} views=${allowed.size} bytes=${bytes()} " +
            entries.joinToString(",") { "${it.folder.name}:${File(it.folder,"original.jpg").length()}" }
        return list
    }

    fun restore(): String = synchronized(lock) {
        try {
            dir.mkdirs()
            staging.deleteRecursively()
            publish(load(),"restored")
        } catch (_: Exception) { health="restore-failed"; list }
    }

    private data class Candidate(val id: String, val size: Long, val url: String)

    // No redirects or shared BFF credentials. Limit both declared and actual body bytes.
    private fun get(url: String, type: String, limit: Long, out: OutputStream): Long {
        val conn = URL(url).openConnection() as HttpsURLConnection
        val start = SystemClock.elapsedRealtime()
        try {
            conn.instanceFollowRedirects = false
            conn.useCaches = false
            conn.connectTimeout = 10000
            conn.readTimeout = 15000
            conn.setRequestProperty("Accept",type)
            check(conn.responseCode == 200 && conn.contentType?.substringBefore(';') == type)
            check(conn.contentLengthLong <= limit)
            var count = 0L
            conn.inputStream.use { input ->
                val buffer = ByteArray(16384)
                while (true) {
                    if (Thread.currentThread().isInterrupted) throw InterruptedException()
                    val n = input.read(buffer)
                    val elapsed = SystemClock.elapsedRealtime() - start
                    check(elapsed <= 45000)
                    if (n < 0) break
                    count += n
                    check(count <= limit)
                    out.write(buffer,0,n)
                    val delay = count * 1000 / 524288 - elapsed
                    if (delay > 0) Thread.sleep(delay)
                }
            }
            return count
        } finally { conn.disconnect() }
    }

    private fun candidates(): List<Candidate> {
        val body = ByteArrayOutputStream()
        get(API,"application/json",262144,body)
        val rows = JSONObject(body.toString("UTF-8")).getJSONArray("data")
        return (0 until rows.length()).mapNotNull { i ->
            val row = rows.optJSONObject(i) ?: return@mapNotNull null
            val id = row.optString("id")
            val size = row.optLong("file_size")
            val url = "https://w.wallhaven.cc/full/${id.take(2)}/wallhaven-$id.jpg"
            if (SOURCE.matches(id) && row.optString("path") == url && size in 1..MAX &&
                row.optString("purity") == "sfw" && row.optString("category") == "general" &&
                row.optString("file_type") == "image/jpeg" &&
                row.optInt("dimension_x") == 3840 && row.optInt("dimension_y") == 2160)
                Candidate(id,size,url) else null
        }.distinctBy { it.id }
    }

    private class LimitedFile(file: File): OutputStream() {
        private val output = file.outputStream()
        private var left = MAX
        override fun write(b: Int) { check(left-- > 0); output.write(b) }
        override fun write(b: ByteArray, off: Int, len: Int) {
            check(len <= left)
            output.write(b,off,len)
            left -= len
        }
        override fun close() = output.close()
    }

    private fun fetch(c: Candidate, entries: List<Entry>): Entry {
        check(staging.deleteRecursively() && staging.mkdir())
        try {
            // Reserve space for BOTH files before writing. No eviction on failed download.
            check(bytes() + c.size + MAX <= BUDGET)
            val original = File(staging,"original.jpg")
            original.outputStream().use { check(get(c.url,"image/jpeg",c.size,it) == c.size) }
            check(bounds(original,3840,2160))
            RandomAccessFile(original,"r").use {
                it.seek(it.length()-2)
                check(it.readUnsignedShort() == 0xffd9)
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = 2
                inScaled = false
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            val bitmap = checkNotNull(BitmapFactory.decodeFile(original.path,opts))
            val view = File(staging,"preview")
            try {
                check(bitmap.width == 1920 && bitmap.height == 1080)
                LimitedFile(view).use { check(bitmap.compress(Bitmap.CompressFormat.JPEG,92,it)) }
            } finally { bitmap.recycle() }
            check(view.length() in 1..MAX && bounds(view,1920,1080))
            val hash = digest(view)
            check(entries.none { it.view.name == hash })
            Os.rename(view.path, File(staging,hash).path)
            val target = File(dir,c.id)
            if (target.exists()) { // only replace a previously invalid pair
                check(entries.none { it.folder == target } && target.deleteRecursively())
            }
            Os.rename(staging.path,target.path)
            return Entry(target,File(target,hash))
        } finally { staging.deleteRecursively() }
    }

    private fun trim(entries: MutableList<Entry>) {
        while (entries.size > COUNT) {
            check(entries.last().folder.deleteRecursively())
            entries.removeAt(entries.lastIndex)
        }
    }

    fun sync(): String = synchronized(lock) {
        val age = System.currentTimeMillis() - marker.lastModified()
        if (allowed.isNotEmpty() && marker.exists() && age in 0 until INTERVAL) return@synchronized list
        var downloaded = 0
        try {
            val entries = load()
            trim(entries)
            val missing = candidates().filter { c -> entries.none { it.folder.name == c.id } }
            val wanted = (COUNT-entries.size).coerceAtLeast(1)
            var failures = 0
            for (c in missing) {
                if (downloaded >= wanted || failures >= 2) break
                health = "fetching=${c.id} downloaded=$downloaded"
                val entry = try { fetch(c,entries) }
                catch (e: InterruptedException) { throw e }
                catch (_: Exception) { failures++; continue }
                entries.add(0,entry)
                downloaded++
                trim(entries)
            }
            if (entries.isNotEmpty() && failures == 0) {
                marker.createNewFile()
                marker.setLastModified(System.currentTimeMillis())
            }
            publish(entries,"api=200 candidates=${missing.size} downloaded=$downloaded failed=$failures")
        } catch (e: Exception) {
            health="retained=${allowed.size} reason=${e.javaClass.simpleName}"
            list
        }
    }
}
