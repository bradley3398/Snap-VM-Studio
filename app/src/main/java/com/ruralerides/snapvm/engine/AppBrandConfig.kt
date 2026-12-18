package com.ruralerides.snapvm.engine

/**
 * Single Source of Truth for public open-source branding, community links,
 * and universal metadata across SnapVM Studio v2.0 (UI, SnapShell, SnapLinux,
 * diagnostic bundles, and desktop shortcuts).
 *
 * Strictly zero private API keys, zero personal device paths, and zero hardcoded
 * package directories.
 */
object AppBrandConfig {
    const val APP_NAME = "SnapVM Studio"
    const val SUITE_NAME = "SnapOS v2.0"
    const val VERSION_TAG = "v2.0 Apex"
    const val CREATOR_NAME = "Lord Bradley Callison"
    const val BRAND_ORG = "Rural Erides"
    const val LICENSE_SPDX = "GPL-2.0-only"

    const val GITHUB_REPO_URL = "https://github.com/bradley3398/Snap-VM-Studio"
    const val GITHUB_ISSUES_URL = "https://github.com/bradley3398/Snap-VM-Studio/issues/new"
    const val GITHUB_RELEASES_URL = "https://github.com/bradley3398/Snap-VM-Studio/releases/latest"
    const val DESKTOP_WEBSITE_URL = "https://bradley3398.github.io/Snap-VM-Studio/"
    const val MOBILE_WEBSITE_URL = "https://bradley3398.github.io/Snap-VM-Studio/mobile.html"
    const val RURAL_ERIDES_YOUTUBE_URL = "https://www.youtube.com/@bradleycallison"

    const val SHARED_DIR_NAME = "SnapShared"
    const val SAVES_SUBDIR = "Saves"
    const val CAPTURES_SUBDIR = "Captures"
    const val SNAPBOX_SUBDIR = "SnapBox"
    const val SNAPSHOTS_SUBDIR = "Snapshots"

    /**
     * Generates a safe, anonymized header for exported diagnostic reports and GitHub issues.
     */
    fun diagnosticReportHeader(deviceSummary: String, appVersion: String): String = buildString {
        appendLine("============================================================")
        appendLine("$APP_NAME ($SUITE_NAME / $appVersion) — Diagnostic Bundle")
        appendLine("Project : $GITHUB_REPO_URL")
        appendLine("License : $LICENSE_SPDX")
        appendLine("Device  : $deviceSummary")
        appendLine("Privacy : User paths, tokens, and personal identifiers scrubbed")
        appendLine("============================================================")
    }
}
