package com.azril.unitylauncher

import android.content.Context
import android.content.Intent

object RuntimeDetector {
    // Android intentionally does not expose a universal API to enumerate arbitrary apps.
    // These package probes are hints only; they do not guarantee a compatible import/launch API.
    private val knownPackages = listOf(
        "com.winlator", "com.winlator.cmod", "com.winlator.frost"
    )
    fun findWindowsRuntimes(context: Context): List<Intent> =
        knownPackages.mapNotNull { pkg ->
            context.packageManager.getLaunchIntentForPackage(pkg)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
}
