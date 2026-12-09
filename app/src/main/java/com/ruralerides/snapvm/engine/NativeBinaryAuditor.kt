package com.ruralerides.snapvm.engine

import android.content.Context
import java.io.File

/**
 * Pass 11.1 — Truth-in-UI Binary Auditor (`NativeBinaryAuditor`).
 *
 * Probes `applicationInfo.nativeLibraryDir` and app-private runtime paths on startup
 * and in Settings/Tools to verify which optional native components are actually installed
 * and executable (`libqemu-system-aarch64.so`, `libqemu-system-x86_64.so`, `passt`,
 * `libntsync_android.so`, Box64, FEXCore, Wayland Turnip, and Microdroid payload).
 *
 * Never expose dead toggles: gray out or badge any feature whose backing binary is missing
 * and show a clear "Runtime Pack Required" hint instead of letting a user enable a flag
 * that silently fails.
 */
object NativeBinaryAuditor {

    enum class ComponentId(
        val displayName: String,
        val runtimePackHint: String,
        val candidateNames: List<String>
    ) {
        QEMU_AARCH64(
            displayName = "QEMU System AArch64 (v10.2+)",
            runtimePackHint = "QEMU ARM64 Core Included",
            candidateNames = listOf("libqemu-system-aarch64.so", "qemu-system-aarch64")
        ),
        QEMU_X86_64(
            displayName = "QEMU System x86_64 (MTTCG)",
            runtimePackHint = "x86_64 Runtime Pack Required",
            candidateNames = listOf("libqemu-system-x86_64.so", "qemu-system-x86_64")
        ),
        PASST_NETWORK(
            displayName = "Passt Userspace Network Daemon",
            runtimePackHint = "Passt Network Pack Required",
            candidateNames = listOf("libpasst.so", "passt")
        ),
        NTSYNC_ANDROID(
            displayName = "ntsync-android Shared-Memory Futex",
            runtimePackHint = "Wine Userspace Pack Required",
            candidateNames = listOf("libntsync_android.so")
        ),
        BOX64_DYNAREC(
            displayName = "Box64 v0.4.0+ ARM64 Dynarec",
            runtimePackHint = "Box64 Runtime Pack Required",
            candidateNames = listOf("libbox64.so", "box64", "libwowbox64.so")
        ),
        FEXCORE_ARM64EC(
            displayName = "FEXCore ARM64EC / Proton 11 Bionic",
            runtimePackHint = "FEXCore ARM64EC Pack Required",
            candidateNames = listOf("libwow64fex.so", "libarm64ecfex.so", "libFEXCore.so", "FEXInterpreter")
        ),
        WAYLAND_TURNIP_DRIVER(
            displayName = "Mesa Turnip Adreno 830 / Wayland Driver",
            runtimePackHint = "AdrenoTools Turnip ZIP Required",
            candidateNames = listOf("libvulkan_freedreno.so", "vulkan.adreno.so")
        ),
        MICRODROID_PAYLOAD(
            displayName = "Protected Microdroid EL2 Payload",
            runtimePackHint = "AVF / Microdroid Payload Required",
            candidateNames = listOf("libmicrodroid_payload.so", "microdroid_config.json")
        )
    }

    data class BinaryComponentStatus(
        val component: ComponentId,
        val isInstalled: Boolean,
        val isExecutable: Boolean,
        val resolvedPath: String?,
        val fileSizeBytes: Long,
        val uiBadgeText: String
    ) {
        val isReady: Boolean get() = isInstalled && isExecutable
    }

    data class NativeBinaryAuditReport(
        val components: Map<ComponentId, BinaryComponentStatus>,
        val auditedTimestampMs: Long = System.currentTimeMillis()
    ) {
        fun isComponentReady(id: ComponentId): Boolean = components[id]?.isReady == true

        fun getUiBadgeOrNull(id: ComponentId): String? {
            val status = components[id] ?: return "Runtime Pack Required"
            return if (status.isReady) null else status.uiBadgeText
        }

        val readyCount: Int get() = components.values.count { it.isReady }
        val totalCount: Int get() = components.size
    }

    @Volatile
    private var cachedReport: NativeBinaryAuditReport? = null

    fun auditAllComponents(context: Context, forceRefresh: Boolean = false): NativeBinaryAuditReport {
        if (!forceRefresh) {
            cachedReport?.let { return it }
        }
        val searchDirs = buildSearchDirectories(context)
        val results = LinkedHashMap<ComponentId, BinaryComponentStatus>()
        for (component in ComponentId.entries) {
            results[component] = probeComponent(component, searchDirs)
        }
        return NativeBinaryAuditReport(components = results).also {
            cachedReport = it
        }
    }

    fun auditFromDirectories(searchDirs: List<File>): NativeBinaryAuditReport {
        val results = LinkedHashMap<ComponentId, BinaryComponentStatus>()
        for (component in ComponentId.entries) {
            results[component] = probeComponent(component, searchDirs)
        }
        return NativeBinaryAuditReport(components = results)
    }

    private fun buildSearchDirectories(context: Context): List<File> {
        val dirs = mutableListOf<File>()
        context.applicationInfo?.nativeLibraryDir?.let { dirs.add(File(it)) }
        val filesDir = context.filesDir
        dirs.add(filesDir)
        dirs.add(File(filesDir, "runtime"))
        dirs.add(File(filesDir, "bin"))
        dirs.add(File(filesDir, "fex/lib"))
        dirs.add(File(filesDir, "box64/lib"))
        dirs.add(File(filesDir, "vulkan_drivers/active"))
        dirs.add(File(filesDir, "containers/shared_bases/proton11_shared_base/lib"))
        return dirs.filter { it.exists() && it.isDirectory }
    }

    private fun probeComponent(
        component: ComponentId,
        searchDirs: List<File>
    ): BinaryComponentStatus {
        for (dir in searchDirs) {
            for (name in component.candidateNames) {
                val candidate = File(dir, name)
                if (candidate.exists() && candidate.isFile && candidate.length() > 0L) {
                    val executable = candidate.canExecute() || candidate.name.endsWith(".json") || candidate.setExecutable(true)
                    return BinaryComponentStatus(
                        component = component,
                        isInstalled = true,
                        isExecutable = executable,
                        resolvedPath = candidate.absolutePath,
                        fileSizeBytes = candidate.length(),
                        uiBadgeText = if (executable) "Installed" else "Permission Denied"
                    )
                }
            }
        }
        return BinaryComponentStatus(
            component = component,
            isInstalled = false,
            isExecutable = false,
            resolvedPath = null,
            fileSizeBytes = 0L,
            uiBadgeText = component.runtimePackHint
        )
    }
}
