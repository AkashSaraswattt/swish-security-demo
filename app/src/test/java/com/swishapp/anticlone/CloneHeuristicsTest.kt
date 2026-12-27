package com.swishapp.anticlone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloneHeuristicsTest {
    private val pkg = "dev.demo.anticlonehost"

    @Test fun dataDir_genuine_forms_pass() {
        assertTrue(CloneHeuristics.dataDirGenuine("/data/data/$pkg", pkg))
        assertTrue(CloneHeuristics.dataDirGenuine("/data/user/0/$pkg", pkg))
        assertTrue(CloneHeuristics.dataDirGenuine("/data/user/10/$pkg", pkg))   // secondary user / managed profile
        assertTrue(CloneHeuristics.dataDirGenuine("/data/user/150/$pkg", pkg))  // OEM secure-folder style ids
    }

    @Test fun dataDir_virtualized_or_foreign_fail() {
        assertFalse(CloneHeuristics.dataDirGenuine("/data/user/0/com.lbe.parallel.intl/parallel_intl/0/$pkg", pkg))
        assertFalse(CloneHeuristics.dataDirGenuine("/data/user/0/$pkg/virtual", pkg))
        assertFalse(CloneHeuristics.dataDirGenuine("/data/user/0/${pkg}x", pkg))
        assertFalse(CloneHeuristics.dataDirGenuine("/storage/emulated/0/$pkg", pkg))
        assertFalse(CloneHeuristics.dataDirGenuine("", pkg))
    }

    @Test fun hostedByCloner_requires_our_paths_inside_the_cloner_tree() {
        assertTrue(CloneHeuristics.hostedByCloner(listOf("/data/user/0/com.lbe.parallel.intl/parallel_intl/0/$pkg")))
        assertTrue(CloneHeuristics.hostedByCloner(listOf("/data/data/$pkg", "/data/app/x/com.excelliance.dualaid/base.apk")))
        assertFalse(CloneHeuristics.hostedByCloner(listOf("/data/user/0/$pkg", "/data/app/~~x/$pkg-1/base.apk")))
        assertFalse(CloneHeuristics.hostedByCloner(emptyList()))
    }

    @Test fun cloner_name_inside_a_filename_is_not_hosting() {
        assertFalse(CloneHeuristics.hostedByCloner(listOf("/data/user/0/$pkg/files/com.lbe.parallel.txt")))
        assertFalse(CloneHeuristics.hostedByCloner(listOf("/data/user/0/$pkg/files/com.lbe.parallel.intl.bak")))
    }

    @Test fun island_is_not_a_cloner_host() {
        assertFalse("com.oasisfeng.island.fdroid" in CloneHeuristics.CLONER_PACKAGES)
        assertFalse(CloneHeuristics.hostedByCloner(listOf("/data/user/10/com.oasisfeng.island.fdroid/x/$pkg")))
    }

    @Test fun maps_generic_video_library_names_do_not_hit() {
        assertFalse(CloneHeuristics.mapsHit(sequenceOf("7f00-7f10 r-xp /system/lib64/libva.so", "/vendor/lib64/libva-android.so")))
        assertFalse(CloneHeuristics.mapsHit(emptySequence()))
    }

    @Test fun maps_specific_virtualization_names_hit_case_insensitively() {
        assertTrue(CloneHeuristics.mapsHit(sequenceOf("/data/app/x/lib/arm64/libVirtualApp.so")))
        assertTrue(CloneHeuristics.mapsHit(sequenceOf("/data/user/0/com.lbe.parallel.intl/lib/libfoo.so")))
    }

    @Test fun processName_unknown_is_not_suspicious() {
        assertTrue(CloneHeuristics.processNameGenuine(null, pkg))
        assertTrue(CloneHeuristics.processNameGenuine(pkg, pkg))
        assertTrue(CloneHeuristics.processNameGenuine("$pkg:remote", pkg))
        assertFalse(CloneHeuristics.processNameGenuine("com.other.app", pkg))
        assertFalse(CloneHeuristics.processNameGenuine("${pkg}x", pkg))
    }

    private fun signals(host: Boolean = false, dir: Boolean = false, maps: Boolean = false, proc: Boolean = false,
                        installed: Boolean = false, secondary: Boolean = false, work: Boolean = false) =
        CloneSignals(host, dir, maps, proc, secondary, work, emulator = false, clonerInstalled = installed)

    @Test fun merely_installed_cloner_is_not_clone_evidence() {
        assertEquals(0, signals(installed = true).hardCount())
    }

    @Test fun advisory_library_hit_is_not_clone_evidence() {
        assertEquals(0, signals(maps = true).hardCount())
        assertEquals(0, signals(maps = true, installed = true).hardCount())
    }

    @Test fun profiles_are_soft_context_not_evidence() {
        assertEquals(0, signals(secondary = true, work = true).hardCount())
    }

    @Test fun real_hosting_signals_count() {
        assertEquals(1, signals(host = true).hardCount())
        assertEquals(2, signals(host = true, dir = true).hardCount())
        assertEquals(3, signals(host = true, dir = true, proc = true, maps = true).hardCount())
    }
}
