package com.azril.unitylauncher

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.StatFs
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

object DeviceInspector {
    fun inspect(context: Context): DeviceCaps {
        val stat = StatFs(context.filesDir.absolutePath)
        val free = stat.availableBytes
        val total = stat.totalBytes

        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)
        val ram = memInfo.totalMem

        val vulkan = context.packageManager.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_VERSION)
        val vulkanVersion = if (vulkan) {
            // FEATURE_VULKAN_HARDWARE_VERSION is a boolean feature flag on many devices;
            // detailed API version requires native query. Report presence only.
            "supported (feature flag present)"
        } else null

        val glInfo = queryGl(context)

        return DeviceCaps(
            abis = Build.SUPPORTED_ABIS.toList(),
            glVersion = glInfo.first,
            vulkanSupported = vulkan,
            vulkanApiVersion = vulkanVersion,
            gpuRenderer = glInfo.second,
            freeBytes = free,
            totalBytes = total,
            ramBytes = ram,
            cpuCores = Runtime.getRuntime().availableProcessors()
        )
    }

    private fun queryGl(context: Context): Pair<String, String?> {
        // Avoid creating a live GLSurfaceView on the UI thread during simple inspect.
        // Return a conservative description; exact GL strings require a bound context.
        return "OpenGL ES (device supports ES 3.0+ feature set if declared)" to null
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024) return String.format("%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024) return String.format("%.1f MB", mb)
        val gb = mb / 1024.0
        return String.format("%.2f GB", gb)
    }
}
