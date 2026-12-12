package com.azril.unitylauncher

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import com.azril.unitylauncher.scan.PeInspector
import com.azril.unitylauncher.scan.UnityMetadata
import com.azril.unitylauncher.util.DiagnosticLog
import com.github.junrar.Archive
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.zip.ZipInputStream
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

object GameInspector {
    private const val MAX_ENTRIES = 100_000
    private const val MAX_BYTES = 20L * 1024 * 1024 * 1024
    private const val MAX_ENTRY_BYTES = 4L * 1024 * 1024 * 1024

    /**
     * @param onProgress optional progress callback (called from background thread)
     * Cancellation is cooperative via the calling coroutine Job.
     */
    suspend fun inspect(
        context: Context,
        uri: Uri,
        mode: ScanMode = ScanMode.FULL,
        onProgress: ((ExtractProgress) -> Unit)? = null
    ): GameProfile {
        val name = displayName(context, uri)
        val lower = name.lowercase()
        DiagnosticLog.i("GameInspector", "Inspect start: $name mode=$mode")

        if (lower.endsWith(".apk")) {
            onProgress?.invoke(ExtractProgress("APK metadata", 0, 0, name, null))
            return inspectApk(context, uri, name)
        }

        // Storage preflight: approximate archive size from content resolver
        val estimated = estimateUriSize(context, uri)
        val caps = DeviceInspector.inspect(context)
        if (estimated > 0 && estimated * 2 > caps.freeBytes) {
            DiagnosticLog.w("GameInspector", "Low storage warning: archive≈$estimated free=${caps.freeBytes}")
        }

        val extracted = File(context.cacheDir, "unity_scan_${System.nanoTime()}").apply { mkdirs() }
        val report = try {
            when {
                lower.endsWith(".zip") -> extractZip(context, uri, extracted, onProgress)
                lower.endsWith(".7z") -> extract7z(context, uri, extracted, onProgress)
                lower.endsWith(".rar") -> extractRar(context, uri, extracted, onProgress)
                else -> throw IllegalArgumentException("Choose an APK, ZIP, 7Z or RAR archive.")
            }
        } catch (e: Exception) {
            extracted.deleteRecursively()
            DiagnosticLog.e("GameInspector", "Extract failed: ${e.message}")
            throw e
        }

        coroutineContext.ensureActive()
        onProgress?.invoke(ExtractProgress("Analyzing structure", report.first, report.second, null, estimated))

        val allEntries = extracted.walkTopDown().toList()
        val files = allEntries.filter { it.isFile }
        val exe = files.firstOrNull { it.extension.equals("exe", true) }
        val data = allEntries.firstOrNull { it.isDirectory && it.name.endsWith("_Data", true) }
        val unityPlayer = files.any {
            it.name.equals("UnityPlayer.dll", true) || it.name.equals("libunity.so", true)
        }
        val gameAssembly = files.any {
            it.name.equals("GameAssembly.dll", true) || it.name.equals("globalgamemanagers", true)
        }

        // Accurate PE architecture
        val pe = if (mode == ScanMode.FULL && exe != null) {
            onProgress?.invoke(ExtractProgress("PE header", report.first, report.second, exe.name, estimated))
            PeInspector.inspect(exe)
        } else null

        val architecture = when {
            pe != null -> pe.machine + if (pe.is64Bit) " (64-bit)" else " (32-bit)"
            else -> "Unknown / PE not parsed"
        }

        // Unity version
        val unityMeta = if (mode == ScanMode.FULL) {
            onProgress?.invoke(ExtractProgress("Unity metadata", report.first, report.second, null, estimated))
            UnityMetadata.inspect(extracted)
        } else UnityMeta(null, null, null, "skipped (quick mode)")

        val findings = mutableListOf(
            "Archive entries inspected: ${report.first}",
            "Extracted bytes: ${report.second}",
            "Storage estimate (archive reported size): ${if (estimated > 0) DeviceInspector.formatBytes(estimated) else "unknown"}",
            "EXE: ${exe?.relativeTo(extracted)?.path ?: "not found"}",
            "Unity data folder: ${data?.relativeTo(extracted)?.path ?: "not found"}",
            "Unity runtime files: ${if (unityPlayer) "found" else "not confirmed"}",
            "Game assembly/global managers: ${if (gameAssembly) "found" else "not confirmed"}"
        )
        pe?.let {
            findings += "PE machine: ${it.machine}"
            findings += "PE subsystem: ${it.subsystem}"
            findings += "PE characteristics: ${it.characteristics}"
        }
        unityMeta.version?.let { findings += "Unity version: $it (from ${unityMeta.source})" }
        unityMeta.productName?.let { findings += "Product: $it" }
        unityMeta.companyName?.let { findings += "Company: $it" }

        val warnings = mutableListOf(
            "Windows executables do not run natively on Android.",
            "Runtime detection is heuristic; supported settings and import APIs vary by runtime.",
            "No executable is launched and no archive content is installed automatically."
        )
        if (exe == null || !exe.exists()) warnings += "No Windows EXE detected; this may not be a complete game build."
        if (estimated > 0 && estimated * 2 > caps.freeBytes) {
            warnings += "Device free storage may be insufficient for extraction + runtime container (estimate ${DeviceInspector.formatBytes(estimated * 2)} needed)."
        }
        if (pe != null && !pe.is64Bit) {
            warnings += "32-bit PE detected; many modern Windows-on-Android runtimes prefer or require 64-bit builds."
        }

        val summary = when {
            exe != null && data != null && unityMeta.version != null ->
                "Unity ${unityMeta.version} Windows game ($architecture)"
            exe != null && data != null ->
                "Likely Unity Windows game structure ($architecture)"
            else -> "Unity game not confirmed"
        }

        val scan = ScanResult(
            findings = findings,
            warnings = warnings,
            architecture = architecture,
            unityVersion = unityMeta.version,
            peInfo = pe,
            hasDataFolder = data != null,
            hasExe = exe != null,
            summary = summary,
            extractedBytes = report.second,
            entryCount = report.first,
            estimatedStorageNeeded = if (estimated > 0) estimated * 2 else report.second * 2
        )

        val options = listOf(
            RuntimeOption("winlator", "Winlator (separately installed)", true,
                "Handoff availability depends on installed build and its own import workflow."),
            RuntimeOption("dxvk", "DXVK / graphics translation", false,
                "Not directly controllable through a generic Android intent; configure inside runtime."),
            RuntimeOption("vkd3d", "VKD3D", false, "Runtime-specific; not assumed available."),
            RuntimeOption("affinity", "CPU affinity", false, "Only if runtime exposes it."),
            RuntimeOption("memory", "Container memory", false, "Only if runtime exposes it.")
        )
        val rec = Recommendation(
            title = "Conservative Windows profile",
            runtime = "External Windows-on-Android runtime",
            settings = "Start with runtime defaults; use a compatible graphics backend offered by that runtime. Do not force unsupported options.",
            reason = "The archive resembles a Unity Windows game. Architecture=${architecture}. " +
                "Actual GPU translation support and runtime options must be verified in the external runtime. " +
                "User can record outcomes in the compatibility database.",
            options = options
        )

        // Keep extracted tree only briefly; production builds may move to a managed games folder.
        // For now leave it so user can point a runtime at cache path if desired, but log the path.
        DiagnosticLog.i("GameInspector", "Scan complete: $summary path=${extracted.absolutePath}")

        return GameProfile(
            id = UUID.randomUUID().toString(),
            name = name,
            kind = GameKind.WINDOWS_GAME,
            source = uri.toString(),
            engineHint = summary,
            packageName = null,
            scan = scan,
            recommendation = rec
        )
    }

    private fun inspectApk(context: Context, uri: Uri, name: String): GameProfile {
        val apkFile = copyToCache(context, uri, "inspect.apk")
        val pkgInfo = context.packageManager.getPackageArchiveInfo(apkFile.absolutePath, 0)
        val pkg = pkgInfo?.packageName
        val findings = mutableListOf("Android APK container detected")
        pkg?.let { findings += "Package: $it" }
        findings += "Device ABIs: ${Build.SUPPORTED_ABIS.joinToString()}"
        val minSdk = if (Build.VERSION.SDK_INT >= 24) pkgInfo?.applicationInfo?.minSdkVersion else null
        minSdk?.let { findings += "minSdkVersion: $it" }

        val scan = ScanResult(
            findings = findings,
            warnings = listOf("APK import is analysis-only; install via Android package installer after reviewing it."),
            architecture = "APK native ABI must be checked against device ABIs",
            unityVersion = null,
            peInfo = null,
            hasDataFolder = false,
            hasExe = false,
            summary = "Android package; installation not performed"
        )
        val rec = Recommendation(
            title = "Android install path",
            runtime = "Android Package Installer",
            settings = "Use APK's declared ABI and Android minimum SDK; no game graphics settings are controlled here.",
            reason = "Android owns installation and runtime settings. Launcher cannot safely rewrite APK configuration.",
            options = listOf(
                RuntimeOption("installer", "Package Installer", true, "Supported Android system path")
            )
        )
        return GameProfile(
            id = UUID.randomUUID().toString(),
            name = name,
            kind = GameKind.ANDROID_APK,
            source = uri.toString(),
            engineHint = "Unity version requires deeper APK metadata inspection",
            packageName = pkg,
            scan = scan,
            recommendation = rec
        )
    }

    private fun estimateUriSize(context: Context, uri: Uri): Long {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use {
            if (it.moveToFirst()) {
                val idx = it.getColumnIndex(OpenableColumns.SIZE)
                if (idx >= 0 && !it.isNull(idx)) return it.getLong(idx)
            }
        }
        return 0L
    }

    private fun displayName(context: Context, uri: Uri): String {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) return it.getString(0) ?: "Imported game"
        }
        return uri.lastPathSegment ?: "Imported game"
    }

    private fun copyToCache(context: Context, uri: Uri, filename: String): File {
        val out = File(context.cacheDir, filename)
        context.contentResolver.openInputStream(uri).use { input ->
            requireNotNull(input) { "Cannot read selected file" }
            FileOutputStream(out).use { output -> input.copyTo(output, 64 * 1024) }
        }
        return out
    }

    private suspend fun extractZip(
        context: Context,
        uri: Uri,
        dest: File,
        onProgress: ((ExtractProgress) -> Unit)?
    ): Pair<Int, Long> {
        var count = 0
        var total = 0L
        context.contentResolver.openInputStream(uri).use { raw ->
            ZipInputStream(BufferedInputStream(requireNotNull(raw))).use { zip ->
                while (true) {
                    coroutineContext.ensureActive()
                    val entry = zip.nextEntry ?: break
                    count++
                    require(count <= MAX_ENTRIES) { "Archive contains too many entries" }
                    val out = safeTarget(dest, entry.name)
                    if (entry.isDirectory) out.mkdirs() else {
                        out.parentFile?.mkdirs()
                        var entryBytes = 0L
                        FileOutputStream(out).use { stream ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                coroutineContext.ensureActive()
                                val n = zip.read(buffer)
                                if (n <= 0) break
                                entryBytes += n; total += n
                                require(entryBytes <= MAX_ENTRY_BYTES && total <= MAX_BYTES) {
                                    "Archive exceeds extraction safety limits"
                                }
                                stream.write(buffer, 0, n)
                            }
                        }
                    }
                    zip.closeEntry()
                    if (count % 25 == 0 || entryBytesLike(total)) {
                        onProgress?.invoke(
                            ExtractProgress("Extracting ZIP", count, total, entry.name, null)
                        )
                    }
                }
            }
        }
        onProgress?.invoke(ExtractProgress("Extracting ZIP", count, total, null, null))
        return count to total
    }

    private suspend fun extract7z(
        context: Context,
        uri: Uri,
        dest: File,
        onProgress: ((ExtractProgress) -> Unit)?
    ): Pair<Int, Long> {
        val archive = copyToCache(context, uri, "import.7z")
        var count = 0
        var total = 0L
        try {
            SevenZFile(archive).use { seven ->
                while (true) {
                    coroutineContext.ensureActive()
                    val entry = seven.nextEntry ?: break
                    count++
                    require(count <= MAX_ENTRIES) { "Archive contains too many entries" }
                    val out = safeTarget(dest, entry.name)
                    if (entry.isDirectory) out.mkdirs() else {
                        out.parentFile?.mkdirs()
                        FileOutputStream(out).use { stream ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                coroutineContext.ensureActive()
                                val n = seven.read(buffer)
                                if (n <= 0) break
                                total += n
                                require(total <= MAX_BYTES) { "Archive exceeds extraction safety limit" }
                                stream.write(buffer, 0, n)
                            }
                        }
                    }
                    if (count % 10 == 0) {
                        onProgress?.invoke(
                            ExtractProgress("Extracting 7Z", count, total, entry.name, null)
                        )
                    }
                }
            }
        } finally {
            archive.delete()
        }
        onProgress?.invoke(ExtractProgress("Extracting 7Z", count, total, null, null))
        return count to total
    }

    private suspend fun extractRar(
        context: Context,
        uri: Uri,
        dest: File,
        onProgress: ((ExtractProgress) -> Unit)?
    ): Pair<Int, Long> {
        val archiveFile = copyToCache(context, uri, "import.rar")
        var count = 0
        var total = 0L
        try {
            Archive(archiveFile).use { archive ->
                var header = archive.nextFileHeader()
                while (header != null) {
                    coroutineContext.ensureActive()
                    count++
                    require(count <= MAX_ENTRIES) { "Archive contains too many entries" }
                    val out = safeTarget(dest, header.fileName)
                    if (header.isDirectory) {
                        out.mkdirs()
                    } else {
                        out.parentFile?.mkdirs()
                        var entryBytes = 0L
                        val limiter = object : java.io.FilterOutputStream(FileOutputStream(out)) {
                            override fun write(b: Int) {
                                entryBytes++; total++
                                require(entryBytes <= MAX_ENTRY_BYTES && total <= MAX_BYTES) {
                                    "Archive exceeds extraction safety limits"
                                }
                                this.out.write(b)
                            }
                            override fun write(b: ByteArray, off: Int, len: Int) {
                                entryBytes += len; total += len
                                require(entryBytes <= MAX_ENTRY_BYTES && total <= MAX_BYTES) {
                                    "Archive exceeds extraction safety limits"
                                }
                                this.out.write(b, off, len)
                            }
                        }
                        limiter.use { archive.extractFile(header, it) }
                    }
                    if (count % 10 == 0) {
                        onProgress?.invoke(
                            ExtractProgress("Extracting RAR", count, total, header.fileName, null)
                        )
                    }
                    header = archive.nextFileHeader()
                }
            }
        } finally {
            archiveFile.delete()
        }
        onProgress?.invoke(ExtractProgress("Extracting RAR", count, total, null, null))
        return count to total
    }

    private fun entryBytesLike(total: Long) = total > 0 && total % (8L * 1024 * 1024) < 65536

    private fun safeTarget(root: File, name: String): File {
        val target = File(root, name).canonicalFile
        require(target.path.startsWith(root.canonicalPath + File.separator) || target == root) {
            "Unsafe archive path rejected"
        }
        return target
    }
}
