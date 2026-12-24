package app.gamenative.villa

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Legge l'architettura e le librerie importate di un eseguibile Windows, senza caricarlo in memoria. */
object PeInspector {

    data class Info(val architecture: String, val is64Bit: Boolean, val imports: List<String>, val size: Long)

    private const val MAX_IMPORTS = 300
    private const val CHPE_POINTER_OFFSET = 0xC8

    private class Section(val va: Long, val size: Long, val raw: Long, val rawSize: Long)

    fun inspect(file: File): Info = RandomAccessFile(file, "r").use { raf ->
        val dos = read(raf, 0, 64)
        if (dos.getShort(0).toInt() != 0x5A4D) throw IOException("not a Windows executable")
        val pe = dos.getInt(0x3C).toLong() and 0xFFFFFFFFL
        val head = read(raf, pe, 24)
        if (head.getInt(0) != 0x4550) throw IOException("not a PE file")
        val machine = head.getShort(4).toInt() and 0xFFFF
        val sectionCount = head.getShort(6).toInt() and 0xFFFF
        val optionalSize = head.getShort(20).toInt() and 0xFFFF
        val optional = read(raf, pe + 24, optionalSize)
        val plus = (optional.getShort(0).toInt() and 0xFFFF) == 0x20B
        val directories = if (plus) 112 else 96
        val imageBase = if (plus) optional.getLong(24) else optional.getInt(28).toLong() and 0xFFFFFFFFL
        val table = read(raf, pe + 24 + optionalSize, sectionCount * 40)
        val sections = (0 until sectionCount).map { i ->
            val o = i * 40
            Section(
                va = u32(table, o + 12),
                size = maxOf(u32(table, o + 8), u32(table, o + 16)),
                raw = u32(table, o + 20),
                rawSize = u32(table, o + 16),
            )
        }

        fun offset(rva: Long): Long? =
            sections.firstOrNull { rva >= it.va && rva < it.va + it.size && rva - it.va < it.rawSize }?.let { it.raw + rva - it.va }

        fun directory(index: Int): Long =
            if (directories + index * 8 + 8 <= optionalSize) u32(optional, directories + index * 8) else 0L

        val hybrid = plus && directory(10).let { rva ->
            val at = if (rva == 0L) null else offset(rva)
            if (at == null) {
                false
            } else {
                val declared = u32(read(raf, at, 4), 0)
                declared >= CHPE_POINTER_OFFSET + 8 && read(raf, at + CHPE_POINTER_OFFSET, 8).getLong(0).let { it != 0L && it >= imageBase }
            }
        }
        val architecture = when (machine) {
            0x8664 -> if (hybrid) "ARM64EC (native ARM code with x64 ABI)" else "x64"
            0xAA64 -> if (hybrid) "ARM64X (ARM64 + ARM64EC)" else "ARM64"
            0x14C -> "x86 (32-bit)"
            0xA641 -> "ARM64EC (native ARM code with x64 ABI)"
            0x1C4 -> "ARM (32-bit)"
            else -> "unknown 0x%x".format(machine)
        }

        val imports = mutableListOf<String>()
        var entry = directory(1).takeIf { it != 0L }?.let { offset(it) }
        while (entry != null && imports.size < MAX_IMPORTS) {
            val nameRva = u32(read(raf, entry, 20), 12)
            if (nameRva == 0L) break
            offset(nameRva)?.let { imports += text(raf, it) }
            entry += 20
        }
        Info(architecture, plus, imports, file.length())
    }

    private fun u32(buffer: ByteBuffer, at: Int): Long = buffer.getInt(at).toLong() and 0xFFFFFFFFL

    private fun read(raf: RandomAccessFile, at: Long, size: Int): ByteBuffer {
        if (at < 0 || size < 0 || at + size > raf.length()) throw IOException("truncated file")
        val bytes = ByteArray(size)
        raf.seek(at)
        raf.readFully(bytes)
        return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    }

    private fun text(raf: RandomAccessFile, at: Long): String {
        raf.seek(at)
        val out = StringBuilder()
        while (out.length < 128) {
            val c = raf.read()
            if (c <= 0) break
            out.append(if (c in 0x20..0x7E) c.toChar() else '?')
        }
        return out.toString()
    }
}
