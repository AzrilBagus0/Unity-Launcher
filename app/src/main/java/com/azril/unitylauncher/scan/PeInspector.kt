package com.azril.unitylauncher.scan

import com.azril.unitylauncher.PeInfo
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Lightweight PE (Portable Executable) header parser.
 * Reads only the DOS + COFF/optional headers needed for architecture detection.
 * Does not execute anything and does not rely on native code.
 */
object PeInspector {

    fun inspect(file: File): PeInfo? {
        if (!file.exists() || !file.isFile || file.length() < 64) return null
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                // DOS header
                val dos = ByteArray(64)
                raf.readFully(dos)
                if (dos[0] != 0x4D.toByte() || dos[1] != 0x5A.toByte()) return null // "MZ"
                val peOffset = ByteBuffer.wrap(dos, 60, 4).order(ByteOrder.LITTLE_ENDIAN).int
                if (peOffset <= 0 || peOffset > file.length() - 24) return null

                raf.seek(peOffset.toLong())
                val sig = ByteArray(4)
                raf.readFully(sig)
                if (sig[0] != 0x50.toByte() || sig[1] != 0x45.toByte() || sig[2] != 0.toByte() || sig[3] != 0.toByte()) {
                    return null // "PE\0\0"
                }

                val coff = ByteArray(20)
                raf.readFully(coff)
                val bb = ByteBuffer.wrap(coff).order(ByteOrder.LITTLE_ENDIAN)
                val machine = bb.short.toInt() and 0xFFFF
                val characteristics = bb.getShort(18).toInt() and 0xFFFF
                val isDll = (characteristics and 0x2000) != 0

                // Optional header magic
                val magicBuf = ByteArray(2)
                raf.readFully(magicBuf)
                val magic = ByteBuffer.wrap(magicBuf).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF
                val is64 = magic == 0x20B // PE32+
                val is32 = magic == 0x10B // PE32
                if (!is64 && !is32) {
                    return PeInfo(machineName(machine), false, isDll, "unknown", null, charString(characteristics))
                }

                // Skip to subsystem (offset depends on PE32 vs PE32+)
                // After magic: major/minor linker (2+2), sizes..., then subsystem at:
                // PE32: offset 68 from start of optional header (magic is at 0)
                // PE32+: offset 68 as well for subsystem field position relative to magic start? 
                // Actually: Standard fields then Windows-specific. Subsystem is at optional-header offset 68 for both.
                raf.seek(peOffset + 4 + 20 + 68L)
                val subBuf = ByteArray(2)
                raf.readFully(subBuf)
                val subsystem = ByteBuffer.wrap(subBuf).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF

                // TimeDateStamp is in COFF at offset 4
                val timestamp = ByteBuffer.wrap(coff, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL

                PeInfo(
                    machine = machineName(machine),
                    is64Bit = is64,
                    isDll = isDll,
                    subsystem = subsystemName(subsystem),
                    timestamp = if (timestamp > 0) timestamp else null,
                    characteristics = charString(characteristics)
                )
            }
        }.getOrNull()
    }

    private fun machineName(code: Int): String = when (code) {
        0x014c -> "i386 (x86)"
        0x8664 -> "AMD64 (x86-64)"
        0x01c0 -> "ARM"
        0x01c4 -> "ARMv7"
        0xaa64 -> "ARM64"
        0x0200 -> "IA64"
        else -> "Unknown (0x${code.toString(16)})"
    }

    private fun subsystemName(code: Int): String = when (code) {
        1 -> "Native"
        2 -> "Windows GUI"
        3 -> "Windows CUI"
        5 -> "OS/2 CUI"
        7 -> "POSIX CUI"
        9 -> "Windows CE GUI"
        10 -> "EFI application"
        else -> "Unknown ($code)"
    }

    private fun charString(c: Int): String {
        val parts = mutableListOf<String>()
        if (c and 0x0001 != 0) parts += "RELOCS_STRIPPED"
        if (c and 0x0002 != 0) parts += "EXECUTABLE"
        if (c and 0x0020 != 0) parts += "LARGE_ADDRESS_AWARE"
        if (c and 0x0100 != 0) parts += "32BIT_MACHINE"
        if (c and 0x2000 != 0) parts += "DLL"
        return parts.joinToString(", ").ifEmpty { "none" }
    }
}
