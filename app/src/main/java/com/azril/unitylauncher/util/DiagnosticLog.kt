package com.azril.unitylauncher.util

import android.content.Context
import com.azril.unitylauncher.DiagnosticEntry
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

object DiagnosticLog {
    private val entries = CopyOnWriteArrayList<DiagnosticEntry>()
    private const val MAX = 2000

    fun i(tag: String, msg: String) = add("INFO", tag, msg)
    fun w(tag: String, msg: String) = add("WARN", tag, msg)
    fun e(tag: String, msg: String) = add("ERROR", tag, msg)
    fun d(tag: String, msg: String) = add("DEBUG", tag, msg)

    private fun add(level: String, tag: String, msg: String) {
        entries.add(DiagnosticEntry(System.currentTimeMillis(), level, tag, msg))
        while (entries.size > MAX) entries.removeAt(0)
    }

    fun snapshot(): List<DiagnosticEntry> = entries.toList()

    fun clear() = entries.clear()

    fun export(context: Context): File {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
        val out = File(context.cacheDir, "unity_launcher_diagnostics_${System.currentTimeMillis()}.txt")
        out.bufferedWriter().use { w ->
            w.appendLine("Universal Unity Launcher – diagnostic export")
            w.appendLine("Generated: ${fmt.format(Date())}")
            w.appendLine("---")
            for (e in entries) {
                w.appendLine("${fmt.format(Date(e.timestamp))} [${e.level}] ${e.tag}: ${e.message}")
            }
        }
        return out
    }
}
