package com.swishapp.anticlone

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.os.UserManager
import java.io.File

/**
 * Environment signals (UNTRUSTED client data; the server decides).
 * Hard: knownClonerHost (we run INSIDE a cloner's directory tree), dataDirMismatch, processNameMismatch.
 * Advisory (never clone evidence on their own): virtualMapsHit, clonerInstalled.
 * Soft context: secondaryProfile, workProfile, emulator (managed/secondary profiles are legitimate).
 */
data class CloneSignals(
    val knownClonerHost: Boolean,
    val dataDirMismatch: Boolean,
    val virtualMapsHit: Boolean,
    val processNameMismatch: Boolean,
    val secondaryProfile: Boolean,
    val workProfile: Boolean,
    val emulator: Boolean,
    val clonerInstalled: Boolean = false, // local/advisory only, not sent as evidence
) {
    fun hardCount(): Int = listOf(knownClonerHost, dataDirMismatch, processNameMismatch).count { it }
}

object CloneSignalCollector {
    fun collect(ctx: Context): CloneSignals {
        val um = ctx.getSystemService(Context.USER_SERVICE) as UserManager
        val pkg = ctx.packageName
        val paths = listOfNotNull(
            canonical(ctx.applicationInfo.dataDir), canonical(ctx.filesDir.path),
            ctx.packageCodePath, ctx.applicationInfo.sourceDir,
        )
        return CloneSignals(
            knownClonerHost = CloneHeuristics.hostedByCloner(paths),
            dataDirMismatch = canonical(ctx.applicationInfo.dataDir)?.let { !CloneHeuristics.dataDirGenuine(it, pkg) } ?: true,
            virtualMapsHit = mapsHit(),
            processNameMismatch = !CloneHeuristics.processNameGenuine(processName(), pkg),
            secondaryProfile = !isPrimaryUser(um),
            workProfile = Build.VERSION.SDK_INT >= 30 && um.isManagedProfile,
            emulator = isEmulator(),
            clonerInstalled = clonerInstalled(ctx),
        )
    }

    private fun canonical(p: String): String? = try { File(p).canonicalPath } catch (_: Exception) { null }

    // Unreadable maps is not suspicious (avoids false positives).
    private fun mapsHit(): Boolean = try {
        File("/proc/self/maps").useLines { CloneHeuristics.mapsHit(it) }
    } catch (_: Exception) { false }

    private fun processName(): String? = if (Build.VERSION.SDK_INT >= 28) android.app.Application.getProcessName() else null

    /** Needs matching <queries> on API 30+. Advisory only: an installed cloner does not mean we are cloned. */
    private fun clonerInstalled(ctx: Context): Boolean = CloneHeuristics.CLONER_PACKAGES.any {
        try {
            if (Build.VERSION.SDK_INT >= 33) ctx.packageManager.getPackageInfo(it, PackageManager.PackageInfoFlags.of(0))
            else @Suppress("DEPRECATION") ctx.packageManager.getPackageInfo(it, 0)
            true
        } catch (_: PackageManager.NameNotFoundException) { false }
    }

    // Not the system user: includes managed/work profiles and secondary users (soft signals, legitimate).
    // Known limitation: owners on Headless-System-User-Mode devices also look "secondary" (soft, passes with device integrity).
    private fun isPrimaryUser(um: UserManager): Boolean = um.isSystemUser || Process.myUid() / 100000 == 0

    private fun isEmulator(): Boolean =
        Build.FINGERPRINT.startsWith("generic") || Build.HARDWARE.contains("goldfish") ||
            Build.HARDWARE.contains("ranchu") || Build.MODEL.contains("Emulator", true)
}
