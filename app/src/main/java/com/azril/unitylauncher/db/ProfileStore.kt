package com.azril.unitylauncher.db

import android.content.Context
import com.azril.unitylauncher.GameProfile
import com.azril.unitylauncher.UserCompatibility
import com.azril.unitylauncher.util.DiagnosticLog
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Lightweight persistent profile store (JSON on disk).
 * Avoids Room/KSP complexity while still providing durable per-game profiles
 * and a user-editable compatibility database.
 */
class ProfileStore(private val context: Context) {
    private val file = File(context.filesDir, "profiles_v2.json")
    private val lock = Any()

    fun list(): List<GameProfile> = synchronized(lock) {
    val arr = loadRaw()
    (0 until arr.length()).mapNotNull { i -> parseProfile(arr.getJSONObject(i)) }
    }

    fun get(id: String): GameProfile? = list().firstOrNull { it.id == id }

    fun upsert(profile: GameProfile): GameProfile = synchronized(lock) {
        val arr = loadRaw()
        var found = false
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            if (o.optString("id") == profile.id) {
                arr.put(i, toJson(profile.copy(updatedAt = System.currentTimeMillis())))
                found = true
                break
            }
        }
        val saved = if (found) profile.copy(updatedAt = System.currentTimeMillis()) else {
            val withId = if (profile.id.isBlank()) profile.copy(id = UUID.randomUUID().toString()) else profile
            arr.put(toJson(withId))
            withId
        }
        saveRaw(arr)
        DiagnosticLog.i("ProfileStore", "Upserted profile ${saved.id} (${saved.name})")
        saved
    }

    fun updateUser(id: String, user: UserCompatibility): GameProfile? = synchronized(lock) {
        val existing = get(id) ?: return null
        upsert(existing.copy(user = user, updatedAt = System.currentTimeMillis()))
    }

    fun delete(id: String) = synchronized(lock) {
        val arr = loadRaw()
        val next = JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            if (o.optString("id") != id) next.put(o)
        }
        saveRaw(next)
        DiagnosticLog.i("ProfileStore", "Deleted profile $id")
    }

    private fun loadRaw(): JSONArray {
        if (!file.exists()) return JSONArray()
        return runCatching {
            JSONArray(file.readText())
        }.getOrElse {
            DiagnosticLog.w("ProfileStore", "Corrupt profiles file, starting empty: ${it.message}")
            JSONArray()
        }
    }

    private fun saveRaw(arr: JSONArray) {
        file.writeText(arr.toString(2))
    }

    private fun toJson(p: GameProfile): JSONObject = JSONObject().apply {
        put("id", p.id)
        put("name", p.name)
        put("kind", p.kind.name)
        put("source", p.source)
        put("engineHint", p.engineHint)
        put("packageName", p.packageName)
        put("createdAt", p.createdAt)
        put("updatedAt", p.updatedAt)
        put("user", JSONObject().apply {
            put("outcome", p.user.outcome)
            put("notes", p.user.notes)
            put("preferredRuntime", p.user.preferredRuntime)
            put("settingsTried", p.user.settingsTried)
            put("lastTestedAt", p.user.lastTestedAt)
        })
        put("scan", JSONObject().apply {
            put("summary", p.scan.summary)
            put("architecture", p.scan.architecture)
            put("unityVersion", p.scan.unityVersion)
            put("hasDataFolder", p.scan.hasDataFolder)
            put("hasExe", p.scan.hasExe)
            put("extractedBytes", p.scan.extractedBytes)
            put("entryCount", p.scan.entryCount)
            put("estimatedStorageNeeded", p.scan.estimatedStorageNeeded)
            put("findings", JSONArray(p.scan.findings))
            put("warnings", JSONArray(p.scan.warnings))
            p.scan.peInfo?.let { pe ->
                put("pe", JSONObject().apply {
                    put("machine", pe.machine)
                    put("is64Bit", pe.is64Bit)
                    put("isDll", pe.isDll)
                    put("subsystem", pe.subsystem)
                    put("timestamp", pe.timestamp)
                    put("characteristics", pe.characteristics)
                })
            }
        })
        put("recommendation", JSONObject().apply {
            put("title", p.recommendation.title)
            put("runtime", p.recommendation.runtime)
            put("settings", p.recommendation.settings)
            put("reason", p.recommendation.reason)
            put("options", JSONArray().also { arr ->
                p.recommendation.options.forEach { o ->
                    arr.put(JSONObject().apply {
                        put("id", o.id)
                        put("label", o.label)
                        put("supported", o.supported)
                        put("note", o.note)
                    })
                }
            })
        })
    }

    private fun parseProfile(o: JSONObject): GameProfile? = runCatching {
        val scanObj = o.getJSONObject("scan")
        val peObj = scanObj.optJSONObject("pe")
        val pe = peObj?.let {
            com.azril.unitylauncher.PeInfo(
                machine = it.optString("machine"),
                is64Bit = it.optBoolean("is64Bit"),
                isDll = it.optBoolean("isDll"),
                subsystem = it.optString("subsystem"),
                timestamp = it.optLong("timestamp").takeIf { t -> t > 0 },
                characteristics = it.optString("characteristics")
            )
        }
        val findings = scanObj.optJSONArray("findings")?.let { ja ->
            (0 until ja.length()).map { ja.getString(it) }
        } ?: emptyList()
        val warnings = scanObj.optJSONArray("warnings")?.let { ja ->
            (0 until ja.length()).map { ja.getString(it) }
        } ?: emptyList()
        val recObj = o.getJSONObject("recommendation")
        val options = recObj.optJSONArray("options")?.let { ja ->
            (0 until ja.length()).map { i ->
                val oo = ja.getJSONObject(i)
                com.azril.unitylauncher.RuntimeOption(
                    oo.optString("id"),
                    oo.optString("label"),
                    oo.optBoolean("supported"),
                    oo.optString("note")
                )
            }
        } ?: emptyList()
        val userObj = o.optJSONObject("user")
        val user = if (userObj != null) {
            UserCompatibility(
                outcome = userObj.optString("outcome", "untested"),
                notes = userObj.optString("notes"),
                preferredRuntime = userObj.optString("preferredRuntime"),
                settingsTried = userObj.optString("settingsTried"),
                lastTestedAt = userObj.optLong("lastTestedAt")
            )
        } else UserCompatibility()

        GameProfile(
            id = o.getString("id"),
            name = o.getString("name"),
            kind = com.azril.unitylauncher.GameKind.valueOf(o.getString("kind")),
            source = o.optString("source"),
            engineHint = o.optString("engineHint"),
            packageName = o.optString("packageName").ifBlank { null },
            scan = com.azril.unitylauncher.ScanResult(
                findings = findings,
                warnings = warnings,
                architecture = scanObj.optString("architecture"),
                unityVersion = scanObj.optString("unityVersion").ifBlank { null },
                peInfo = pe,
                hasDataFolder = scanObj.optBoolean("hasDataFolder"),
                hasExe = scanObj.optBoolean("hasExe"),
                summary = scanObj.optString("summary"),
                extractedBytes = scanObj.optLong("extractedBytes"),
                entryCount = scanObj.optInt("entryCount"),
                estimatedStorageNeeded = scanObj.optLong("estimatedStorageNeeded")
            ),
            recommendation = com.azril.unitylauncher.Recommendation(
                title = recObj.optString("title"),
                runtime = recObj.optString("runtime"),
                settings = recObj.optString("settings"),
                reason = recObj.optString("reason"),
                options = options
            ),
            user = user,
            createdAt = o.optLong("createdAt"),
            updatedAt = o.optLong("updatedAt")
        )
    }.onFailure {
        DiagnosticLog.w("ProfileStore", "Skip bad profile entry: ${it.message}")
    }.getOrNull()
}
