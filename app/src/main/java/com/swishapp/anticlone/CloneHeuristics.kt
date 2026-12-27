package com.swishapp.anticlone

/**
 * Pure (no android.*) heuristics so they can be unit-tested on the JVM.
 * All results are advisory client signals: bypassable by root/hooking. Trust comes from
 * Play Integrity + server-side key attestation, not from these.
 */
object CloneHeuristics {
    /** Known cloner/virtual-space hosts. Presence of one INSTALLED is NOT evidence of cloning. */
    val CLONER_PACKAGES = listOf(
        "com.lbe.parallel", "com.lbe.parallel.intl", "com.excelliance.dualaid", "com.ludashi.dualspace",
        "io.va.exposed", "com.waxmoon.ma.gp", "com.parallel.space.lite", "com.polestar.super.clone",
        "com.excean.maiqian",
        // Deliberately NOT listed: Island/Shelter (legitimate work-profile isolation tools).
    )

    /** Specific virtual-space library names only. Generic names (e.g. "libva" = VA-API video) are excluded. ADVISORY. */
    val VIRTUAL_MAP_MARKERS = listOf("virtualapp", "lbe.parallel", "dualspace", "vxposed", "vmos")

    private val USER_DIR = Regex("^/data/user/\\d+/")

    /** Genuine installs live at /data/user/<id>/<pkg> or /data/data/<pkg>. */
    fun dataDirGenuine(dir: String, pkg: String): Boolean =
        dir == "/data/data/$pkg" || (dir.startsWith("/data/user/") && USER_DIR.find(dir)?.let { dir.substring(it.range.last + 1) == pkg } == true)

    /** True only if our own storage/code paths sit INSIDE a known cloner's directory tree (we are hosted by it). */
    fun hostedByCloner(paths: List<String>, cloners: List<String> = CLONER_PACKAGES): Boolean =
        paths.any { p -> p.split('/').any { seg -> seg in cloners } }

    /** Advisory: specific virtualization library names mapped into this process. */
    fun mapsHit(lines: Sequence<String>, markers: List<String> = VIRTUAL_MAP_MARKERS): Boolean =
        lines.any { l -> markers.any { l.contains(it, ignoreCase = true) } }

    /** Unknown (null) is not suspicious. Valid: the package or one of its ":sub" processes. */
    fun processNameGenuine(name: String?, pkg: String): Boolean =
        name == null || name == pkg || name.startsWith("$pkg:")
}
