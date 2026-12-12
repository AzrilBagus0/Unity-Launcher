package com.azril.unitylauncher

enum class GameKind { ANDROID_APK, WINDOWS_GAME, UNKNOWN }

enum class ScanMode { QUICK, FULL }

data class DeviceCaps(
    val abis: List<String>,
    val glVersion: String,
    val vulkanSupported: Boolean,
    val vulkanApiVersion: String?,
    val gpuRenderer: String?,
    val freeBytes: Long,
    val totalBytes: Long,
    val ramBytes: Long,
    val cpuCores: Int
)

data class PeInfo(
    val machine: String,
    val is64Bit: Boolean,
    val isDll: Boolean,
    val subsystem: String,
    val timestamp: Long?,
    val characteristics: String
)

data class UnityMeta(
    val version: String?,
    val productName: String?,
    val companyName: String?,
    val source: String
)

data class ScanResult(
    val findings: List<String>,
    val warnings: List<String>,
    val architecture: String,
    val unityVersion: String?,
    val peInfo: PeInfo?,
    val hasDataFolder: Boolean,
    val hasExe: Boolean,
    val summary: String,
    val extractedBytes: Long = 0,
    val entryCount: Int = 0,
    val estimatedStorageNeeded: Long = 0
)

data class RuntimeOption(
    val id: String,
    val label: String,
    val supported: Boolean,
    val note: String
)

data class Recommendation(
    val title: String,
    val runtime: String,
    val settings: String,
    val reason: String,
    val options: List<RuntimeOption>
)

/** User-editable compatibility outcome stored with the profile. */
data class UserCompatibility(
    val outcome: String = "untested", // untested | works | partial | fails
    val notes: String = "",
    val preferredRuntime: String = "",
    val settingsTried: String = "",
    val lastTestedAt: Long = 0L
)

data class GameProfile(
    val id: String,
    val name: String,
    val kind: GameKind,
    val source: String,
    val engineHint: String,
    val packageName: String?,
    val scan: ScanResult,
    val recommendation: Recommendation,
    val user: UserCompatibility = UserCompatibility(),
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

data class ExtractProgress(
    val phase: String,
    val entriesProcessed: Int,
    val bytesProcessed: Long,
    val currentEntry: String?,
    val estimatedTotalBytes: Long?
)

data class DiagnosticEntry(
    val timestamp: Long,
    val level: String,
    val tag: String,
    val message: String
)
