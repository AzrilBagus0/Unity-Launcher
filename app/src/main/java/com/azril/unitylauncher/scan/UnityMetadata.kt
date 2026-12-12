package com.azril.unitylauncher.scan

import com.azril.unitylauncher.UnityMeta
import java.io.File
import java.io.RandomAccessFile
import java.nio.charset.Charset

/**
 * Best-effort Unity version / product metadata extraction.
 * Looks for printable version strings near the start of common Unity data files.
 * Does not claim perfect accuracy for every Unity release.
 */
object UnityMetadata {

    private val versionRegex = Regex("""\b(20\d{2}\.\d+\.\d+[a-z]\d+)\b""")
    private val productHints = listOf("ProductName", "companyName", "productName")

    fun inspect(root: File): UnityMeta {
        val candidates = listOf(
            "globalgamemanagers",
            "data.unity3d",
            "resources.assets",
            "sharedassets0.assets"
        )
        var version: String? = null
        var product: String? = null
        var company: String? = null
        var source = "not found"

        val dataDirs = root.walkTopDown()
            .filter { it.isDirectory && it.name.endsWith("_Data", ignoreCase = true) }
            .toList()

        val searchRoots = if (dataDirs.isNotEmpty()) dataDirs else listOf(root)

        for (dir in searchRoots) {
            for (name in candidates) {
                val f = File(dir, name)
                if (!f.isFile || f.length() < 32) continue
                val text = sampleAscii(f, 256 * 1024)
                if (version == null) {
                    versionRegex.find(text)?.groupValues?.getOrNull(1)?.let {
                        version = it
                        source = f.relativeTo(root).path
                    }
                }
                // crude product/company scrape from nearby printable runs
                if (product == null) {
                    val pn = extractNear(text, "ProductName") ?: extractNear(text, "productName")
                    if (pn != null) product = pn
                }
                if (company == null) {
                    val cn = extractNear(text, "companyName") ?: extractNear(text, "CompanyName")
                    if (cn != null) company = cn
                }
                if (version != null && product != null) break
            }
            if (version != null) break
        }

        // Also check for UnityPlayer.dll version resource is out of scope (needs PE resource parse).
        // Filename heuristics intentionally avoided.

        return UnityMeta(version, product, company, source)
    }

    private fun sampleAscii(file: File, maxBytes: Int): String {
        val size = minOf(file.length(), maxBytes.toLong()).toInt()
        val buf = ByteArray(size)
        RandomAccessFile(file, "r").use { it.readFully(buf) }
        // keep mostly printable ASCII, replace others with space to help regex
        val sb = StringBuilder(size)
        for (b in buf) {
            val c = b.toInt() and 0xFF
            sb.append(if (c in 32..126) c.toChar() else ' ')
        }
        return sb.toString()
    }

    private fun extractNear(text: String, key: String): String? {
        val idx = text.indexOf(key, ignoreCase = true)
        if (idx < 0) return null
        val window = text.substring(idx, minOf(text.length, idx + 200))
        // find a following printable token of reasonable length
        val token = Regex("""[A-Za-z0-9][A-Za-z0-9 _.\-]{2,48}""").find(window, key.length)?.value
        return token?.trim()?.takeIf { it.length in 3..48 && !it.equals(key, true) }
    }
}
