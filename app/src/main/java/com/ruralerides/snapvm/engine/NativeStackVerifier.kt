package com.ruralerides.snapvm.engine

import android.content.Context
import com.ruralerides.snapvm.core.gpu.GpuVulkanJniProbe
import org.json.JSONArray
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files

/**
 * Runtime native stack verifier that checks:
 * 1. Real `dlopen(path, RTLD_NOW)` (via JNI `libsnapvm_core.so` or ARM64 ART `System.load` fallback)
 *    across topologically ordered shared `.so` libraries in `bionic_arm64_sysroot/usr/lib/` and
 *    `nativeLibraryDir`, capturing exact `dlerror()` output on any failure.
 * 2. Box64 wrapped ARM64 library + Wine/VirGL WSI dependency alias parity in `bionic_arm64_sysroot/usr/lib/`.
 */
object NativeStackVerifier {

    /**
     * Standard Box64 wrapped ARM64 libraries + Wine/VirGL/Vulkan WSI targets checked for sysroot parity.
     * Note: `libGL.so.1` is intentionally optional (only staged when Mesa/GLVND is active to avoid
     * GStreamer `libgstgl` hangs when no GLX ICD is present).
     */
    val BOX64_AND_WINE_REQUIRED_SONAMES: List<String> = listOf(
        "libEGL.so.1",
        "libGLESv2.so.2",
        "libvulkan.so.1",
        "libX11.so.6",
        "libX11-xcb.so.1",
        "libXext.so.6",
        "libXrandr.so.2",
        "libXfixes.so.3",
        "libXcursor.so.1",
        "libXi.so.6",
        "libXrender.so.1",
        "libXxf86vm.so.1",
        "libXinerama.so.1",
        "libXcomposite.so.1",
        "libXdamage.so.1",
        "libXtst.so.6",
        "libxshmfence.so.1",
        "libxkbcommon.so.0",
        "libxkbcommon-x11.so.0",
        "libxcb.so.1",
        "libxcb-dri3.so.0",
        "libxcb-present.so.0",
        "libxcb-shm.so.0",
        "libxcb-sync.so.1",
        "libxcb-randr.so.0",
        "libxcb-xfixes.so.0",
        "libxcb-glx.so.0",
        "libxcb-icccm.so.4",
        "libxcb-image.so.0",
        "libxcb-keysyms.so.1",
        "libxcb-xkb.so.1",
        "libdrm.so.2",
        "libpulse.so.0",
        "libpulse-simple.so.0",
        "libopenal.so.1",
        "libSDL2-2.0.so.0",
        "libmpg123.so.0",
        "libvorbis.so.0",
        "libvorbisfile.so.3",
        "libogg.so.0",
        "libopus.so.0",
        "libFLAC.so.14",
        "libsndfile.so.1",
        "libasound.so.2",
        "libfreetype.so.6",
        "libfontconfig.so.1",
        "libharfbuzz.so.0",
        "libfribidi.so.0",
        "libgraphite2.so.3",
        "libpng16.so.16",
        "libjpeg.so.8",
        "libwebp.so.7",
        "libtiff.so.6",
        "libz.so.1",
        "libzstd.so.1",
        "libbz2.so.1.0",
        "liblzma.so.5",
        "libbrotlidec.so.1",
        "libbrotlicommon.so.1",
        "libgnutls.so.30",
        "libkrb5.so.3",
        "libgssapi_krb5.so.2",
        "libcurl.so.4",
        "libnghttp2.so.14",
        "libldap.so.2",
        "liblber.so.2",
        "libiconv.so.2",
        "libudev.so.1",
        "libusb-1.0.so.0",
        "libpcap.so.1",
        "libOpenCL.so.1",
        "libvulkan_wrapper.so",
        "libadrenotools.so"
    )

    private val STANDALONE_EXECUTABLE_NAMES: Set<String> = setOf(
        "libbox64.so",
        "libwowbox64.so",
        "libFEXInterpreter.so",
        "libfex_emu.so",
        "libbusybox.so",
        "libproot.so",
        "libproot_loader.so",
        "libproot_loader32.so",
        "libqemu-img.so",
        "libqemu-system-aarch64.so",
        "libqemu-system-i386.so",
        "libqemu-system-x86_64.so",
        "libswtpm.so",
        "libswtpm_ioctl.so",
        "libswtpm_setup.so",
        "libvirgl_test_server.so",
        "libvirgl_test_server_android.so",
        "libvirgl_render_server.so"
    )

    data class DlopenCheckEntry(
        val label: String,
        val path: String,
        val passed: Boolean,
        val dlerror: String = ""
    )

    data class NativeStackReport(
        val nativeLibraryDir: String,
        val sysrootLibDir: String,
        val jniLoaded: Boolean,
        val totalChecked: Int,
        val passedCount: Int,
        val failedCount: Int,
        val skippedExecutables: Int,
        val box64MatchedCount: Int,
        val box64TotalCount: Int,
        val missingBox64Aliases: List<String>,
        val failures: List<DlopenCheckEntry>,
        val summaryLine: String
    )

    /**
     * Checks whether [file] is an ARM64 `ET_DYN` shared library without `PT_INTERP`
     * (so `dlopen(RTLD_NOW)` will not choke on a standalone executable like `libbox64.so`).
     */
    fun isDlopenTestableSharedLibrary(file: File): Boolean {
        if (file.name in STANDALONE_EXECUTABLE_NAMES) return false
        if (!file.exists() || !file.isFile || file.length() < 64L) return false
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val hdr = ByteArray(64)
                if (raf.read(hdr) < 64) return@use false
                if (hdr[0] != 0x7F.toByte() || hdr[1] != 'E'.code.toByte() ||
                    hdr[2] != 'L'.code.toByte() || hdr[3] != 'F'.code.toByte() ||
                    hdr[4] != 2.toByte()
                ) return@use false
                val bb = ByteBuffer.wrap(hdr).order(ByteOrder.LITTLE_ENDIAN)
                val eType = bb.getShort(16).toInt() and 0xFFFF
                val eMachine = bb.getShort(18).toInt() and 0xFFFF
                if (eType != 3 /* ET_DYN */ || eMachine != 183 /* EM_AARCH64 */) return@use false
                val ePhoff = bb.getLong(32)
                val ePhentsize = bb.getShort(54).toInt() and 0xFFFF
                val ePhnum = bb.getShort(56).toInt() and 0xFFFF
                if (ePhoff <= 0L || ePhentsize < 56 || ePhnum !in 1..128) return@use true
                val phBuf = ByteArray(ePhentsize * ePhnum)
                raf.seek(ePhoff)
                val got = raf.read(phBuf)
                val phBb = ByteBuffer.wrap(phBuf, 0, got.coerceAtLeast(0)).order(ByteOrder.LITTLE_ENDIAN)
                val actual = got / ePhentsize
                for (i in 0 until actual) {
                    val pType = phBb.getInt(i * ePhentsize)
                    if (pType == 3 /* PT_INTERP */) return@use false
                }
                true
            }
        }.getOrDefault(false)
    }

    private data class ElfDynMeta(
        val soname: String,
        val needed: List<String>
    )

    private fun readElf64DynMeta(file: File): ElfDynMeta {
        return runCatching {
            val bytes = file.readBytes()
            if (bytes.size < 64 || bytes[0] != 0x7F.toByte() || bytes[4] != 2.toByte()) {
                return@runCatching ElfDynMeta(file.name, emptyList())
            }
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val ePhoff = bb.getLong(32)
            val ePhentsize = bb.getShort(54).toInt() and 0xFFFF
            val ePhnum = bb.getShort(56).toInt() and 0xFFFF
            val loads = ArrayList<Triple<Long, Long, Long>>()
            var dynOff = -1L
            var dynSz = 0L
            for (i in 0 until ePhnum) {
                val off = (ePhoff + i.toLong() * ePhentsize).toInt()
                if (off < 0 || off + 56 > bytes.size) break
                val pType = bb.getInt(off)
                val pOffset = bb.getLong(off + 8)
                val pVaddr = bb.getLong(off + 16)
                val pFilesz = bb.getLong(off + 32)
                if (pType == 1 /* PT_LOAD */) {
                    loads += Triple(pVaddr, pVaddr + pFilesz, pOffset)
                } else if (pType == 2 /* PT_DYNAMIC */) {
                    dynOff = pOffset
                    dynSz = pFilesz
                }
            }
            if (dynOff < 0L || dynSz <= 0L) return@runCatching ElfDynMeta(file.name, emptyList())
            fun v2o(va: Long): Int? {
                for ((v0, v1, fo) in loads) {
                    if (va in v0 until v1) return (fo + (va - v0)).toInt()
                }
                return null
            }
            var strtabVa = -1L
            var sonameOff = -1
            val neededOffs = mutableListOf<Int>()
            var p = dynOff.toInt()
            val end = minOf(bytes.size - 16, (dynOff + dynSz).toInt())
            while (p in 0..end) {
                val tag = bb.getLong(p)
                val value = bb.getLong(p + 8)
                if (tag == 0L) break
                when (tag) {
                    1L /* DT_NEEDED */ -> neededOffs += value.toInt()
                    5L /* DT_STRTAB */ -> strtabVa = value
                    14L /* DT_SONAME */ -> sonameOff = value.toInt()
                }
                p += 16
            }
            val strtabOff = if (strtabVa >= 0L) v2o(strtabVa) else null
            if (strtabOff == null) return@runCatching ElfDynMeta(file.name, emptyList())
            fun readStr(rel: Int): String {
                if (rel < 0) return ""
                val start = strtabOff + rel
                if (start !in 0 until bytes.size) return ""
                var e = start
                while (e < bytes.size && bytes[e] != 0.toByte()) e++
                return String(bytes, start, e - start, Charsets.UTF_8)
            }
            val soname = readStr(sonameOff).ifEmpty { file.name }
            val needed = neededOffs.map { readStr(it) }.filter { it.isNotEmpty() }
            ElfDynMeta(soname, needed)
        }.getOrDefault(ElfDynMeta(file.name, emptyList()))
    }

    internal fun topologicallySortElfPaths(paths: List<String>): List<String> {
        val metaByPath = paths.associateWith { p ->
            val f = File(p)
            readElf64DynMeta(runCatching { f.canonicalFile }.getOrDefault(f))
        }
        val providerBySoname = linkedMapOf<String, String>()
        for (p in paths) {
            val meta = metaByPath[p] ?: continue
            providerBySoname.putIfAbsent(meta.soname, p)
            providerBySoname.putIfAbsent(File(p).name, p)
        }
        val visited = hashSetOf<String>()
        val visiting = hashSetOf<String>()
        val ordered = ArrayList<String>(paths.size)
        fun dfs(p: String) {
            if (p in visited || p in visiting) return
            visiting += p
            val deps = metaByPath[p]?.needed.orEmpty()
            for (dep in deps) {
                val depPath = providerBySoname[dep]
                if (depPath != null && depPath != p) {
                    dfs(depPath)
                }
            }
            visiting -= p
            visited += p
            ordered += p
        }
        for (p in paths) dfs(p)
        return ordered
    }

    internal fun isArm64AndroidDevice(): Boolean {
        val arch = System.getProperty("os.arch").orEmpty().lowercase()
        val vm = System.getProperty("java.vm.name").orEmpty()
        val vendor = System.getProperty("java.specification.vendor").orEmpty()
        val isAndroidVm = vm.contains("Dalvik", ignoreCase = true) || vendor.contains("Android", ignoreCase = true)
        return isAndroidVm && (arch.contains("aarch64") || arch.contains("arm64"))
    }

    fun auditSysrootBox64Coverage(sysrootLibDir: File): Pair<List<String>, List<String>> {
        val present = mutableListOf<String>()
        val missing = mutableListOf<String>()
        for (soname in BOX64_AND_WINE_REQUIRED_SONAMES) {
            val f = File(sysrootLibDir, soname)
            val exists = f.exists() || Files.isSymbolicLink(f.toPath())
            if (exists) {
                present += soname
            } else {
                missing += soname
            }
        }
        return present to missing
    }

    fun verifyNativeStack(context: Context): NativeStackReport =
        verifyNativeStack(
            filesDir = context.filesDir,
            nativeLibraryDir = context.applicationInfo.nativeLibraryDir.orEmpty()
        )

    fun verifyNativeStack(
        filesDir: File,
        nativeLibraryDir: String
    ): NativeStackReport {
        // Ensure sysroot symlinks and runtime aliases are up-to-date before probing dlopen().
        runCatching {
            WinlatorSysrootProvisioner.repairBionicExpatAndFontconfigLinks(filesDir, nativeLibraryDir)
            WinlatorSysrootProvisioner.ensureAndroidSysvShmAndX11Aliases(filesDir, nativeLibraryDir, null)
            SnapVirgl3dSidecar.ensureRuntimeSonameAliases(filesDir, nativeLibraryDir)
        }

        val nativeDir = File(nativeLibraryDir)
        val sysrootLibDir = File(filesDir, "bionic_arm64_sysroot/usr/lib")
        val (_, missingBox64) = auditSysrootBox64Coverage(sysrootLibDir)

        val candidatePaths = linkedMapOf<String, String>()
        val seenCanonicalTargets = hashSetOf<String>()
        var skipped = 0

        if (sysrootLibDir.isDirectory) {
            sysrootLibDir.listFiles()?.sortedBy { it.name }?.forEach { file ->
                if (file.name.contains(".so")) {
                    val resolved = runCatching { file.canonicalFile }.getOrDefault(file)
                    if (isDlopenTestableSharedLibrary(resolved)) {
                        candidatePaths[file.absolutePath] = "sysroot/${file.name}"
                        seenCanonicalTargets += resolved.absolutePath
                    }
                }
            }
        }

        if (nativeDir.isDirectory) {
            nativeDir.listFiles()?.sortedBy { it.name }?.forEach { file ->
                if (file.name.endsWith(".so")) {
                    val resolved = runCatching { file.canonicalFile }.getOrDefault(file)
                    if (isDlopenTestableSharedLibrary(file)) {
                        if (resolved.absolutePath !in seenCanonicalTargets) {
                            candidatePaths[file.absolutePath] = "jniLibs/${file.name}"
                        }
                    } else {
                        skipped++
                    }
                }
            }
        }

        val pathList = topologicallySortElfPaths(candidatePaths.keys.toList())
        val rawJson = GpuVulkanJniProbe.verifyDlopenBatchOrNull(pathList)
        val entries = mutableListOf<DlopenCheckEntry>()
        var probeBackend = ""

        if (!rawJson.isNullOrBlank()) {
            probeBackend = "JNI dlopen(RTLD_NOW)"
            runCatching {
                val arr = JSONArray(rawJson)
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val path = obj.optString("path")
                    val ok = obj.optBoolean("ok", false)
                    val err = obj.optString("error")
                    entries += DlopenCheckEntry(
                        label = candidatePaths[path] ?: File(path).name,
                        path = path,
                        passed = ok,
                        dlerror = err
                    )
                }
            }
        } else if (isArm64AndroidDevice() && pathList.isNotEmpty()) {
            probeBackend = "ART System.load(RTLD_NOW)"
            for (path in pathList) {
                val label = candidatePaths[path] ?: File(path).name
                try {
                    System.load(path)
                    entries += DlopenCheckEntry(label = label, path = path, passed = true)
                } catch (e: Throwable) {
                    entries += DlopenCheckEntry(
                        label = label,
                        path = path,
                        passed = false,
                        dlerror = e.message ?: e.javaClass.simpleName
                    )
                }
            }
        }

        val passed = entries.count { it.passed }
        val failures = entries.filter { !it.passed }
        val runtimeProbeActive = probeBackend.isNotEmpty()
        val box64Matched = BOX64_AND_WINE_REQUIRED_SONAMES.size - missingBox64.size

        val summary = buildString {
            if (!runtimeProbeActive) {
                append("Native dlopen probe unavailable on host JVM; ")
            } else {
                append("$probeBackend: $passed/${entries.size} passed")
                if (failures.isNotEmpty()) append(" (${failures.size} failed)")
                append(" • ")
            }
            append("Box64/WSI sysroot: $box64Matched/${BOX64_AND_WINE_REQUIRED_SONAMES.size} staged")
            if (skipped > 0) append(" ($skipped executables skipped)")
        }

        return NativeStackReport(
            nativeLibraryDir = nativeLibraryDir,
            sysrootLibDir = sysrootLibDir.absolutePath,
            jniLoaded = runtimeProbeActive,
            totalChecked = entries.size,
            passedCount = passed,
            failedCount = failures.size,
            skippedExecutables = skipped,
            box64MatchedCount = box64Matched,
            box64TotalCount = BOX64_AND_WINE_REQUIRED_SONAMES.size,
            missingBox64Aliases = missingBox64,
            failures = failures,
            summaryLine = summary
        )
    }
}
