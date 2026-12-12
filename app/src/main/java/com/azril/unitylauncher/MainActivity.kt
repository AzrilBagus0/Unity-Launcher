package com.azril.unitylauncher

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.azril.unitylauncher.db.ProfileStore
import com.azril.unitylauncher.util.DiagnosticLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {
    private lateinit var status: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var progressLabel: TextView
    private lateinit var list: LinearLayout
    private lateinit var store: ProfileStore
    private var profiles = mutableListOf<GameProfile>()
    private var scanJob: Job? = null
    private var scanMode = ScanMode.FULL

    private val bg = 0xFF0D0F14.toInt()
    private val cardBg = 0xFF161B22.toInt()
    private val accent = 0xFF7C5CFC.toInt()
    private val textPrimary = 0xFFE6EDF3.toInt()
    private val textMuted = 0xFF8B949E.toInt()
    private val okGreen = 0xFF3FB950.toInt()
    private val warnAmber = 0xFFD29922.toInt()
    private val badRed = 0xFFF85149.toInt()

    private val importer = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importUri(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = ProfileStore(this)
        window.statusBarColor = bg
        window.navigationBarColor = bg

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
            setPadding(dp(16), dp(20), dp(16), dp(12))
        }

        // Header
        root.addView(TextView(this).apply {
            text = "Universal Unity Launcher"
            textSize = 22f
            setTextColor(accent)
            typeface = Typeface.DEFAULT_BOLD
        })
        root.addView(TextView(this).apply {
            text = "v2.0 · Full Compatibility Manager"
            textSize = 13f
            setTextColor(textMuted)
            setPadding(0, dp(2), 0, dp(12))
        })

        // Toolbar row
        val toolbar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        toolbar.addView(chipButton("Import", accent) {
            importer.launch(
                arrayOf(
                    "application/vnd.android.package-archive",
                    "application/zip",
                    "application/x-7z-compressed",
                    "application/vnd.rar",
                    "application/octet-stream"
                )
            )
        }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(6) })
        toolbar.addView(chipButton("Cancel", badRed) {
            scanJob?.cancel()
            status.text = "Scan cancelled."
            progressBar.visibility = View.GONE
            progressLabel.visibility = View.GONE
        }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(6) })
        toolbar.addView(chipButton("Logs", textMuted) { showDiagnostics() },
            LinearLayout.LayoutParams(0, dp(44), 1f))
        root.addView(toolbar)

        // Scan mode
        val modeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, dp(4))
            gravity = Gravity.CENTER_VERTICAL
        }
        modeRow.addView(TextView(this).apply {
            text = "Scan mode:"
            setTextColor(textMuted)
            textSize = 13f
        })
        val modeGroup = RadioGroup(this).apply { orientation = LinearLayout.HORIZONTAL }
        val full = RadioButton(this).apply {
            text = "Full"
            setTextColor(textPrimary)
            isChecked = true
            setOnClickListener { scanMode = ScanMode.FULL }
        }
        val quick = RadioButton(this).apply {
            text = "Quick"
            setTextColor(textPrimary)
            setOnClickListener { scanMode = ScanMode.QUICK }
        }
        modeGroup.addView(full)
        modeGroup.addView(quick)
        modeRow.addView(modeGroup)
        root.addView(modeRow)

        status = TextView(this).apply {
            setTextColor(textPrimary)
            textSize = 13f
            setPadding(0, dp(8), 0, dp(4))
        }
        root.addView(status)

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            visibility = View.GONE
        }
        root.addView(progressBar)
        progressLabel = TextView(this).apply {
            setTextColor(textMuted)
            textSize = 12f
            visibility = View.GONE
        }
        root.addView(progressLabel)

        val scroll = ScrollView(this)
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(list)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        setContentView(root)
        refreshDeviceSummary()
        loadProfiles()
    }

    private fun chipButton(label: String, color: Int, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            setTextColor(Color.WHITE)
            textSize = 13f
            background = GradientDrawable().apply {
                cornerRadius = dp(22).toFloat()
                setColor(color)
            }
            setOnClickListener { onClick() }
        }
    }

    private fun refreshDeviceSummary() {
        val caps = DeviceInspector.inspect(this)
        status.text = buildString {
            append("Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})\n")
            append("ABIs: ${caps.abis.joinToString()}\n")
            append("Vulkan: ${if (caps.vulkanSupported) "yes" else "no"}")
            caps.vulkanApiVersion?.let { append(" · $it") }
            append("\n")
            append("Storage free: ${DeviceInspector.formatBytes(caps.freeBytes)} / ${DeviceInspector.formatBytes(caps.totalBytes)}\n")
            append("RAM: ${DeviceInspector.formatBytes(caps.ramBytes)} · CPU cores: ${caps.cpuCores}")
        }
    }

    private fun loadProfiles() {
        profiles = store.list().sortedByDescending { it.updatedAt }.toMutableList()
        renderProfiles()
    }

    private fun importUri(uri: Uri) {
        if (scanJob?.isActive == true) {
            Toast.makeText(this, "A scan is already running. Cancel it first.", Toast.LENGTH_SHORT).show()
            return
        }
        status.text = "Importing…"
        progressBar.visibility = View.VISIBLE
        progressLabel.visibility = View.VISIBLE
        progressLabel.text = "Starting…"
        DiagnosticLog.i("UI", "Import requested mode=$scanMode")

        scanJob = lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    GameInspector.inspect(this@MainActivity, uri, scanMode) { p ->
                        runOnUiThread {
                            progressLabel.text = buildString {
                                append(p.phase)
                                if (p.entriesProcessed > 0) append(" · ${p.entriesProcessed} entries")
                                if (p.bytesProcessed > 0) append(" · ${DeviceInspector.formatBytes(p.bytesProcessed)}")
                                p.currentEntry?.let { append("\n$it") }
                            }
                        }
                    }
                }
                val saved = store.upsert(result)
                profiles.removeAll { it.id == saved.id }
                profiles.add(0, saved)
                renderProfiles()
                status.text = "Imported: ${saved.name}"
                DiagnosticLog.i("UI", "Import success ${saved.id}")
            } catch (e: kotlinx.coroutines.CancellationException) {
                status.text = "Scan cancelled."
                DiagnosticLog.w("UI", "Import cancelled")
            } catch (e: Exception) {
                status.text = "Import failed: ${e.message ?: e.javaClass.simpleName}"
                DiagnosticLog.e("UI", "Import failed: ${e.message}")
            } finally {
                progressBar.visibility = View.GONE
                progressLabel.visibility = View.GONE
                scanJob = null
            }
        }
    }

    private fun renderProfiles() {
        list.removeAllViews()
        if (profiles.isEmpty()) {
            list.addView(TextView(this).apply {
                text = "No profiles yet. Import an APK, ZIP, 7Z or RAR."
                setTextColor(textMuted)
                setPadding(0, dp(24), 0, 0)
            })
            return
        }
        profiles.forEach { profile ->
            list.addView(buildCard(profile), LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = dp(12)
            })
        }
    }

    private fun buildCard(profile: GameProfile): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(cardBg)
                setStroke(dp(1), 0xFF21262D.toInt())
            }
        }
        card.addView(TextView(this).apply {
            text = profile.name
            textSize = 17f
            setTextColor(textPrimary)
            typeface = Typeface.DEFAULT_BOLD
        })
        card.addView(TextView(this).apply {
            text = "${profile.kind} · ${profile.engineHint}"
            textSize = 12f
            setTextColor(textMuted)
            setPadding(0, dp(2), 0, dp(4))
        })
        card.addView(TextView(this).apply {
            text = profile.scan.summary
            textSize = 13f
            setTextColor(textPrimary)
        })
        val outcomeColor = when (profile.user.outcome) {
            "works" -> okGreen
            "partial" -> warnAmber
            "fails" -> badRed
            else -> textMuted
        }
        card.addView(TextView(this).apply {
            text = "Compatibility: ${profile.user.outcome}" +
                if (profile.user.notes.isNotBlank()) " · ${profile.user.notes.take(60)}" else ""
            textSize = 12f
            setTextColor(outcomeColor)
            setPadding(0, dp(4), 0, dp(6))
        })

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(smallBtn("Details") { showDetails(profile) })
        actions.addView(smallBtn("Edit") { editCompatibility(profile) })
        actions.addView(smallBtn("Launch") { launchProfile(profile) })
        actions.addView(smallBtn("Delete") {
            store.delete(profile.id)
            profiles.removeAll { it.id == profile.id }
            renderProfiles()
        })
        card.addView(actions)
        return card
    }

    private fun smallBtn(label: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            textSize = 11f
            setTextColor(textPrimary)
            setPadding(dp(8), dp(4), dp(8), dp(4))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(0xFF21262D.toInt())
            }
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(-2, dp(36)).apply { marginEnd = dp(6) }
        }
    }

    private fun showDetails(p: GameProfile) {
        val text = buildString {
            appendLine("Type: ${p.kind}")
            appendLine("Architecture: ${p.scan.architecture}")
            p.scan.unityVersion?.let { appendLine("Unity: $it") }
            p.scan.peInfo?.let {
                appendLine("PE: ${it.machine} · ${it.subsystem} · ${if (it.is64Bit) "64-bit" else "32-bit"}")
            }
            appendLine("Entries: ${p.scan.entryCount} · Extracted: ${DeviceInspector.formatBytes(p.scan.extractedBytes)}")
            if (p.scan.estimatedStorageNeeded > 0) {
                appendLine("Est. storage needed: ${DeviceInspector.formatBytes(p.scan.estimatedStorageNeeded)}")
            }
            appendLine()
            appendLine("Findings:")
            p.scan.findings.forEach { appendLine("• $it") }
            appendLine()
            appendLine("Warnings:")
            p.scan.warnings.forEach { appendLine("• $it") }
            appendLine()
            appendLine("Recommended: ${p.recommendation.title}")
            appendLine(p.recommendation.reason)
            appendLine()
            appendLine("User outcome: ${p.user.outcome}")
            if (p.user.notes.isNotBlank()) appendLine("Notes: ${p.user.notes}")
            if (p.user.settingsTried.isNotBlank()) appendLine("Settings tried: ${p.user.settingsTried}")
            appendLine()
            appendLine("Only options exposed by the chosen runtime can be applied. Test & rollback must be done inside the runtime when no public API exists.")
        }
        AlertDialog.Builder(this, androidx.appcompat.R.style.Theme_AppCompat_Dialog_Alert)
            .setTitle(p.name)
            .setMessage(text)
            .setPositiveButton("OK", null)
            .show()
    }

    private fun editCompatibility(p: GameProfile) {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(8))
        }
        layout.addView(TextView(this).apply {
            text = "Outcome"
            setTextColor(textMuted)
        })
        val outcomes = arrayOf("untested", "works", "partial", "fails")
        val spinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, outcomes)
            setSelection(outcomes.indexOf(p.user.outcome).coerceAtLeast(0))
        }
        layout.addView(spinner)

        layout.addView(TextView(this).apply {
            text = "Notes"
            setTextColor(textMuted)
            setPadding(0, dp(10), 0, 0)
        })
        val notes = EditText(this).apply {
            setText(p.user.notes)
            setTextColor(textPrimary)
            setHintTextColor(textMuted)
            minLines = 2
        }
        layout.addView(notes)

        layout.addView(TextView(this).apply {
            text = "Settings tried (manual)"
            setTextColor(textMuted)
            setPadding(0, dp(10), 0, 0)
        })
        val settings = EditText(this).apply {
            setText(p.user.settingsTried)
            setTextColor(textPrimary)
            setHintTextColor(textMuted)
            minLines = 2
        }
        layout.addView(settings)

        layout.addView(TextView(this).apply {
            text = "Preferred runtime package / name"
            setTextColor(textMuted)
            setPadding(0, dp(10), 0, 0)
        })
        val runtime = EditText(this).apply {
            setText(p.user.preferredRuntime)
            setTextColor(textPrimary)
            setHintTextColor(textMuted)
        }
        layout.addView(runtime)

        AlertDialog.Builder(this, androidx.appcompat.R.style.Theme_AppCompat_Dialog_Alert)
            .setTitle("Edit compatibility · ${p.name}")
            .setView(layout)
            .setPositiveButton("Save") { _, _ ->
                val updated = store.updateUser(
                    p.id,
                    UserCompatibility(
                        outcome = spinner.selectedItem as String,
                        notes = notes.text.toString(),
                        preferredRuntime = runtime.text.toString(),
                        settingsTried = settings.text.toString(),
                        lastTestedAt = System.currentTimeMillis()
                    )
                )
                if (updated != null) {
                    val idx = profiles.indexOfFirst { it.id == p.id }
                    if (idx >= 0) profiles[idx] = updated
                    renderProfiles()
                    Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun launchProfile(p: GameProfile) {
        when (p.kind) {
            GameKind.ANDROID_APK -> {
                val intent = packageManager.getLaunchIntentForPackage(p.packageName.orEmpty())
                if (intent != null) startActivity(intent)
                else Toast.makeText(
                    this,
                    "APK must be installed through Android's package installer first. Importing does not install it.",
                    Toast.LENGTH_LONG
                ).show()
            }
            GameKind.WINDOWS_GAME -> {
                val candidates = RuntimeDetector.findWindowsRuntimes(this)
                if (candidates.isEmpty()) {
                    Toast.makeText(
                        this,
                        "No supported Windows-on-Android runtime detected. Install a compatible runtime such as Winlator, then open it and import the game folder manually.",
                        Toast.LENGTH_LONG
                    ).show()
                } else {
                    try {
                        startActivity(Intent.createChooser(candidates.first(), "Open with Windows runtime"))
                    } catch (_: Exception) {
                        Toast.makeText(
                            this,
                            "Runtime detected, but no public handoff contract is available. Open the runtime and import the extracted game folder there.",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
            GameKind.UNKNOWN -> Toast.makeText(this, "Unknown profile type", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showDiagnostics() {
        val snap = DiagnosticLog.snapshot()
        val preview = snap.takeLast(40).joinToString("\n") {
            val t = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date(it.timestamp))
            "$t [${it.level}] ${it.tag}: ${it.message}"
        }.ifBlank { "(no entries yet)" }

        AlertDialog.Builder(this, androidx.appcompat.R.style.Theme_AppCompat_Dialog_Alert)
            .setTitle("Diagnostics (${snap.size})")
            .setMessage(preview)
            .setPositiveButton("Export") { _, _ ->
                try {
                    val file = DiagnosticLog.export(this)
                    val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    startActivity(Intent.createChooser(send, "Export diagnostics"))
                } catch (e: Exception) {
                    Toast.makeText(this, "Export failed: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
            .setNeutralButton("Clear") { _, _ -> DiagnosticLog.clear() }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
