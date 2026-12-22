package app.gamenative.yompix

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import org.apache.commons.compress.archivers.zip.ZipFile
import org.tukaani.xz.LZMAInputStream

/**
 * Ignyx Play: reads Valve's own list of Steam client packages (the file `steam_client_win64` on Valve's
 * update servers) and unpacks those packages. No Android and no network in here, so it runs in plain tests.
 * A package is a zip, or a zip inside Valve's "VZ" wrapper: 'VZa', 4 bytes, LZMA properties (5 bytes),
 * LZMA data, CRC-32 and size of the unpacked data, 'zv'.
 */
object IgnyxValvePackages {
    /** [name] on the server, its exact size and SHA-256 as Valve lists them; [vz] when it is VZ-wrapped. */
    data class Pkg(val name: String, val size: Long, val sha256: String, val vz: Boolean)

    data class Manifest(val version: String, val packages: List<Pkg>) {
        val totalSize: Long get() = packages.sumOf { it.size }
    }

    private val ENTRY = Regex(
        "\"file\"\\s+\"([^\"]+)\"\\s+\"size\"\\s+\"(\\d+)\"\\s+\"sha2\"\\s+\"([0-9a-f]{64})\"" +
            "(?:\\s+\"zipvz\"\\s+\"([^\"]+)\"\\s+\"sha2vz\"\\s+\"([0-9a-f]{64})\")?",
    )
    private val SAFE_NAME = Regex("^[A-Za-z0-9._-]+$")

    /** Special builds of the launcher for other regions, not for this install. */
    private val OTHER_REGION = listOf("steamrow", "steamchina")
    private val REQUIRED = listOf("steam_win64.zip", "bins_win64.zip", "bins_cef_win64.zip", "bins_webhelpers_win64.zip")

    fun parse(text: String): Manifest {
        val version = Regex("\"version\"\\s+\"(\\d+)\"").find(text)?.groupValues?.get(1)
            ?: throw IOException("Steam client list has no version")
        val packages = ENTRY.findAll(text).mapNotNull { m ->
            val (file, size, sha, vzFile, vzSha) = m.destructured
            if (OTHER_REGION.any { file.contains(it) }) return@mapNotNull null
            val pkg = if (vzFile.isNotEmpty()) {
                Pkg(vzFile, vzFile.substringAfterLast('_').toLongOrNull() ?: 0L, vzSha, true)
            } else {
                Pkg(file, size.toLong(), sha, false)
            }
            if (!SAFE_NAME.matches(pkg.name) || pkg.size <= 0L) throw IOException("Unexpected entry in the Steam client list")
            pkg
        }.toList()
        REQUIRED.forEach { r -> if (packages.none { it.name.startsWith(r) }) throw IOException("Steam client list lacks $r") }
        return Manifest(version, packages)
    }

    fun isIntact(file: File, pkg: Pkg): Boolean {
        if (!file.isFile || file.length() != pkg.size) return false
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) } == pkg.sha256
    }

    /** Unpacks [file] into [dest] (names keep the case Valve uses; see [moveInto]). Returns the number of files. */
    fun unpack(file: File, pkg: Pkg, dest: File): Int {
        if (!pkg.vz) return unzip(file, dest)
        val size: Long
        val crc: Long
        val header = ByteArray(12)
        RandomAccessFile(file, "r").use { raf ->
            if (raf.length() < 22) throw IOException("${pkg.name}: too short")
            raf.readFully(header)
            val foot = ByteArray(10)
            raf.seek(raf.length() - 10)
            raf.readFully(foot)
            if (header[0] != 'V'.code.toByte() || header[1] != 'Z'.code.toByte() || header[2] != 'a'.code.toByte() ||
                foot[8] != 'z'.code.toByte() || foot[9] != 'v'.code.toByte()
            ) {
                throw IOException("${pkg.name}: not a VZ package")
            }
            crc = le32(foot, 0)
            size = le32(foot, 4)
        }
        file.inputStream().buffered(1 shl 16).use { raw ->
            var skip = 12L
            while (skip > 0) skip -= raw.skip(skip).also { if (it <= 0) throw IOException("${pkg.name}: cut off") }
            val lzma = LZMAInputStream(raw, size, header[7], le32(header, 8).toInt())
            // Valve's streams have both a known size and an end mark; the checksum below decides.
            lzma.enableRelaxedEndCondition()
            val inner = File(dest.parentFile, dest.name + ".zip")
            try {
                val checked = CheckedInputStream(lzma, CRC32())
                inner.outputStream().use { checked.copyTo(it, 1 shl 16) }
                if (inner.length() != size || checked.checksum.value != crc) throw IOException("${pkg.name}: checksum differs")
                return unzip(inner, dest)
            } finally {
                inner.delete()
            }
        }
    }

    private fun le32(b: ByteArray, at: Int): Long =
        (0..3).fold(0L) { acc, i -> acc or ((b[at + i].toLong() and 0xff) shl (8 * i)) }

    /**
     * Read through the zip's own directory: some of Valve's zips don't begin with a file entry, and Android's
     * own ZipFile refuses those ("Entry at offset zero has invalid LFH signature"), so commons-compress reads them.
     */
    private fun unzip(file: File, dest: File): Int {
        val root = dest.canonicalPath + File.separator
        var count = 0
        ZipFile.builder().setFile(file).get().use { zip ->
            for (e in zip.entriesInPhysicalOrder) {
                val name = e.name.replace('\\', '/')
                val out = File(dest, name)
                if (!(out.canonicalPath + File.separator).startsWith(root)) throw IOException("Unexpected path in a Steam package")
                if (name.endsWith("/")) {
                    out.mkdirs()
                    continue
                }
                out.parentFile?.mkdirs()
                zip.getInputStream(e).use { input -> out.outputStream().use { input.copyTo(it, 1 shl 16) } }
                if (e.time > 0) out.setLastModified(e.time)
                count++
            }
        }
        if (count == 0) throw IOException("Empty Steam package")
        return count
    }

    /**
     * Moves everything under [from] into [to], replacing files of the same name. Windows doesn't tell
     * `Steam.exe` from `steam.exe`, this file system does, so existing names are matched without regard to
     * case and never end up twice. A link at a file's place is replaced as a link, not followed.
     */
    fun moveInto(from: File, to: File) {
        if (!to.isDirectory && !to.mkdirs()) throw IOException("Can't create ${to.name}")
        // Kept up to date while moving: a package can hold two spellings of one folder itself.
        val existing = to.list().orEmpty().groupByTo(HashMap()) { it.lowercase() }
        from.listFiles().orEmpty().forEach { src ->
            val same = existing.getOrPut(src.name.lowercase()) { mutableListOf() }
            if (src.isDirectory) {
                val dir = same.map { File(to, it) }.firstOrNull { it.isDirectory } ?: File(to, src.name).also { same.add(src.name) }
                moveInto(src, dir)
            } else {
                same.map { File(to, it) }.filterNot { it.isDirectory }.forEach { it.delete() }
                same.removeAll { !File(to, it).isDirectory }
                same.add(src.name)
                val target = File(to, src.name)
                if (!src.renameTo(target)) {
                    src.copyTo(target, overwrite = true)
                    src.delete()
                }
            }
        }
        from.delete()
    }
}
