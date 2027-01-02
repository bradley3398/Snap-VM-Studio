package com.ruralerides.snapvm

import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.IsoImagePackager
import com.ruralerides.snapvm.engine.IsoOsDetector
import com.ruralerides.snapvm.engine.QemuCommandBuilder
import com.ruralerides.snapvm.engine.QemuNextGenGpuAndAeroEngine
import com.ruralerides.snapvm.engine.QmpClient
import com.ruralerides.snapvm.engine.QmpResponse
import com.ruralerides.snapvm.engine.QmpVmSnapshotInfo
import com.ruralerides.snapvm.engine.RelayHostInfoSnapshot
import com.ruralerides.snapvm.engine.RelaySnapshotBridge
import com.ruralerides.snapvm.engine.SnapGuestRelayServer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SnapGuestRelayAndStudioSuiteTest {

    private fun httpCall(
        port: Int,
        method: String,
        path: String,
        body: ByteArray? = null,
        contentType: String? = null
    ): Pair<Int, String> {
        val conn = URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 5000
        conn.readTimeout = 5000
        if (contentType != null) {
            conn.setRequestProperty("Content-Type", contentType)
        }
        if (body != null) {
            conn.doOutput = true
            conn.outputStream.use { it.write(body) }
        }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() } ?: ""
        conn.disconnect()
        return code to text
    }

    @Test
    fun relayServer_servesTelemetryCatalogHostShareAndSecurityGuards() {
        val tempRoot = Files.createTempDirectory("snapvm_relay_test").toFile()
        val hostShareDir = File(tempRoot, "hostshare").apply { mkdirs() }
        val cacheDir = File(tempRoot, "cache").apply { mkdirs() }
        val openedUrls = mutableListOf<String>()

        val sampleSnapshotHmp = """
            List of snapshots present on all disks:
            ID        TAG               VM SIZE                DATE     VM CLOCK
            --        clean_boot        512 MiB 2027-01-01 12:00:00 00:04:12.345
        """.trimIndent()

        val bridge = object : RelaySnapshotBridge {
            override fun listSnapshots(): Pair<Boolean, List<QmpVmSnapshotInfo>> =
                true to QmpClient.parseInfoSnapshotsOutput(sampleSnapshotHmp)

            override fun saveSnapshot(label: String): QmpResponse =
                QmpResponse(success = true, rawJson = """{"return":""}""", message = "Saved snapshot $label")

            override fun deleteSnapshot(label: String): QmpResponse =
                QmpResponse(success = true, rawJson = """{"return":""}""", message = "Deleted snapshot $label")
        }

        val server = SnapGuestRelayServer(
            sharedFabricDir = hostShareDir,
            downloadCacheDir = cacheDir,
            bindPort = 0,
            hostInfoProvider = {
                RelayHostInfoSnapshot(
                    deviceModel = "SM-S936U",
                    manufacturer = "samsung",
                    socName = "SM8750",
                    gpuName = "Turnip Adreno 830",
                    viewportWidth = 2340,
                    viewportHeight = 1080,
                    batteryPercent = 88,
                    isCharging = true,
                    hostTotalRamMb = 12288L,
                    hostAvailableRamMb = 5200L,
                    socTempC = 44f,
                    displayPath = "QGE 3D-AHB",
                    targetHz = 120,
                    vmId = 15,
                    vmName = "Windows 7 Aero Glass"
                )
            },
            snapshotBridgeProvider = { bridge },
            openUrlHandler = { url ->
                openedUrls.add(url)
                true
            }
        )

        try {
            assertTrue("Relay server should start cleanly on ephemeral localhost port", server.start())
            val port = server.actualPort
            assertTrue(port > 0)

            // 1. Ping & HostInfo
            val (pingCode, pingBody) = httpCall(port, "GET", "/api/ping")
            assertEquals(200, pingCode)
            assertTrue(JSONObject(pingBody).getBoolean("ok"))

            val (infoCode, infoBody) = httpCall(port, "GET", "/api/hostinfo")
            assertEquals(200, infoCode)
            val infoJson = JSONObject(infoBody)
            assertEquals("SM-S936U", infoJson.getString("deviceModel"))
            assertEquals(2340, infoJson.getInt("viewportWidth"))
            assertEquals(120, infoJson.getInt("targetHz"))

            // 2. Catalog (17+ verified official TLS 1.3 allowlist packages)
            val (catCode, catBody) = httpCall(port, "GET", "/api/catalog")
            assertEquals(200, catCode)
            val catJson = JSONObject(catBody)
            assertTrue(catJson.getJSONArray("packages").length() >= 17)

            // 3. HostShare CRUD + Path Traversal Block
            val (putCode, _) = httpCall(
                port, "PUT", "/api/hostshare/put?name=notes/hello.txt",
                "Bradley Callison - Rural ERides".toByteArray(StandardCharsets.UTF_8),
                "text/plain"
            )
            assertEquals(200, putCode)

            val (listCode, listBody) = httpCall(port, "GET", "/api/hostshare/list")
            assertEquals(200, listCode)
            val files = JSONObject(listBody).getJSONArray("files")
            assertEquals(1, files.length())
            assertEquals("notes/hello.txt", files.getJSONObject(0).getString("name"))

            val (getCode, getBody) = httpCall(port, "GET", "/api/hostshare/get?name=notes/hello.txt")
            assertEquals(200, getCode)
            assertEquals("Bradley Callison - Rural ERides", getBody)

            val (travCode, _) = httpCall(port, "GET", "/api/hostshare/get?name=../../etc/passwd")
            assertEquals(400, travCode)

            val (delCode, _) = httpCall(port, "DELETE", "/api/hostshare/delete?name=notes/hello.txt")
            assertEquals(200, delCode)

            // 4. Open URL scheme validation (allow https, reject file://)
            val (goodUrlCode, _) = httpCall(
                port, "POST", "/api/open-url",
                """{"url":"https://ruralerides.com"}""".toByteArray(StandardCharsets.UTF_8),
                "application/json"
            )
            assertEquals(200, goodUrlCode)
            assertEquals(listOf("https://ruralerides.com"), openedUrls)

            val (badUrlCode, _) = httpCall(
                port, "POST", "/api/open-url",
                """{"url":"file:///etc/hosts"}""".toByteArray(StandardCharsets.UTF_8),
                "application/json"
            )
            assertEquals(400, badUrlCode)

            // 5. QMP Snapshots Time-Machine endpoints
            val (snapsCode, snapsBody) = httpCall(port, "GET", "/api/vm/snapshots")
            assertEquals(200, snapsCode)
            val snapsArr = JSONObject(snapsBody).getJSONArray("snapshots")
            assertEquals(1, snapsArr.length())
            assertEquals("clean_boot", snapsArr.getJSONObject(0).getString("tag"))

            val (mkSnapCode, _) = httpCall(port, "POST", "/api/vm/snapshot?label=before_driver", ByteArray(0), "application/json")
            assertEquals(200, mkSnapCode)

            val (rmSnapCode, _) = httpCall(port, "DELETE", "/api/vm/snapshot?label=before_driver")
            assertEquals(200, rmSnapCode)
        } finally {
            server.stop()
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun qmpParser_extractsSnapshotRowsAndIgnoresHeaders() {
        val raw = """
            List of snapshots present on all disks:
            ID        TAG               VM SIZE                DATE     VM CLOCK
            1         aero_ready        640 MiB 2027-01-01 09:15:22 00:12:44.010
            2         before_update     710 MiB 2027-01-01 10:30:05 01:05:19.220
        """.trimIndent()
        val parsed = QmpClient.parseInfoSnapshotsOutput(raw)
        assertEquals(2, parsed.size)
        assertEquals("aero_ready", parsed[0].tag)
        assertEquals("640 MiB", parsed[0].vmSize)
        assertEquals("before_update", parsed[1].tag)
    }

    @Test
    fun vmvgaRouting_defaultsXpWin10Win11AndLocksWin7Vgpu9() {
        val xpPreset = QemuCommandBuilder.VM_PRESETS.first { it.id == "WINXP_X64_EDITION" }
        assertEquals(QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK, xpPreset.vgaCard)
        assertEquals("AC97", xpPreset.audioDevice)
        assertEquals("ide", xpPreset.storageController)

        val win10Preset = QemuCommandBuilder.VM_PRESETS.first { it.id == "WIN10_X86_64_MTTCG_EXTREME" }
        assertEquals(QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK, win10Preset.vgaCard)

        val xpDet = IsoOsDetector.inspectBytes("Windows_XP_Professional_x64.iso", ByteArray(0))
        assertEquals(QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK, xpDet.vgaCard)

        val win11Det = IsoOsDetector.inspectBytes("Win11_24H2_English_x64.iso", ByteArray(0))
        assertEquals(QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK, win11Det.vgaCard)

        val win7Vm = VirtualMachineEntity(
            id = 15,
            name = "Windows 7 Aero Glass",
            osFamily = "Windows",
            architecture = "x86_64",
            cpuCores = 4,
            ramLimitMb = 4096,
            primaryImageUri = "file:///win7.qcow2",
            primaryImageName = "win7.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 0L
        )
        assertEquals(9, QemuNextGenGpuAndAeroEngine.resolveVgpuGeneration(win7Vm))

        val win11Vm = VirtualMachineEntity(
            id = 20,
            name = "Windows 11 Pro",
            osFamily = "Windows",
            architecture = "x86_64",
            cpuCores = 4,
            ramLimitMb = 6144,
            primaryImageUri = "file:///win11.qcow2",
            primaryImageName = "win11.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 0L
        )
        assertEquals(10, QemuNextGenGpuAndAeroEngine.resolveVgpuGeneration(win11Vm))

        val card = QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK
        assertEquals(128, QemuNextGenGpuAndAeroEngine.resolveEffectiveVramMb(card, 0, true, 9))
        assertEquals(256, QemuNextGenGpuAndAeroEngine.resolveEffectiveVramMb(card, 512, true, 9))
        assertEquals(256, QemuNextGenGpuAndAeroEngine.resolveEffectiveVramMb(card, 0, true, 10))
        assertEquals(512, QemuNextGenGpuAndAeroEngine.resolveEffectiveVramMb(card, 512, true, 10))
    }

    @Test
    fun isoStaging_embedsGuestStudioAutorunAndBranding() {
        val tempRoot = Files.createTempDirectory("snapvm_iso_stage_test").toFile()
        try {
            val outIso = File(tempRoot, "aerotools_test.iso")
            val rawFiles = linkedMapOf(
                "SnapVMStudio.exe" to "MZ_DUMMY_X64".toByteArray(),
                "SnapVMStudio_x86.exe" to "MZ_DUMMY_X86".toByteArray(),
                "autorun.inf" to QemuNextGenGpuAndAeroEngine.GUEST_STUDIO_AUTORUN_INF.toByteArray(),
                "DISPLAY/snapvm_res.exe" to "MZ_RES".toByteArray()
            )
            val result = IsoImagePackager.packageRawFilesToIso(rawFiles, outIso, "SNAPVM_AERO")
            assertTrue(result.isoFile.exists() && result.isoSizeBytes > 0)

            val bytes = result.isoFile.readBytes()
            fun containsSubseq(haystack: ByteArray, needle: ByteArray): Boolean {
                if (needle.isEmpty() || haystack.size < needle.size) return false
                outer@ for (i in 0..(haystack.size - needle.size)) {
                    for (j in needle.indices) {
                        if (haystack[i + j] != needle[j]) continue@outer
                    }
                    return true
                }
                return false
            }

            assertTrue(containsSubseq(bytes, "SnapVMStudio.exe".toByteArray(StandardCharsets.UTF_16BE)))
            assertTrue(containsSubseq(bytes, "SnapVMStudio_x86.exe".toByteArray(StandardCharsets.UTF_16BE)))
            assertTrue(containsSubseq(bytes, "autorun.inf".toByteArray(StandardCharsets.UTF_16BE)))
            assertTrue(containsSubseq(bytes, "Bradley Callison".toByteArray(StandardCharsets.UTF_8)))
            assertTrue(containsSubseq(bytes, "Rural ERides".toByteArray(StandardCharsets.UTF_8)))
            assertFalse(QemuNextGenGpuAndAeroEngine.GUEST_STUDIO_AUTORUN_INF.isBlank())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun ciWorkflow_guestStudioLinksUuidAndAllRequiredMingwLibs() {
        val repoRoot = generateSequence(File(".").absoluteFile) { it.parentFile }
            .firstOrNull { File(it, ".github/workflows/build.yml").isFile }
            ?: error("Could not locate repo root")
        val workflow = File(repoRoot, ".github/workflows/build.yml").readText()
        val studioLibLines = workflow.lines().filter { it.trimStart().startsWith("STUDIO_LIBS=") }
        assertTrue("Expected at least 2 STUDIO_LIBS entries in build.yml", studioLibLines.size >= 2)
        val requiredLibs = listOf(
            "-lws2_32", "-lcomctl32", "-lcomdlg32", "-lshell32",
            "-lgdi32", "-lmsimg32", "-luser32", "-ladvapi32",
            "-lsetupapi", "-lcfgmgr32", "-lwinmm", "-lole32", "-luuid"
        )
        for (line in studioLibLines) {
            for (lib in requiredLibs) {
                assertTrue("Expected $lib in '$line'", line.contains(lib))
            }
            assertTrue(
                "Expected -luuid after -lole32 in '$line'",
                line.indexOf("-luuid") > line.indexOf("-lole32")
            )
        }
    }

    @Test
    fun relayServer_expandedCatalogFieldsCachedFlagAndHttp403Guards() {
        val tempRoot = Files.createTempDirectory("snapvm_relay_v2_test").toFile()
        val hostShareDir = File(tempRoot, "hostshare").apply { mkdirs() }
        val cacheDir = File(tempRoot, "cache").apply { mkdirs() }

        // Pre-seed one cached file (> 1 KiB) to verify cached=true & cachedBytes
        val seeded = File(cacheDir, "ProcessExplorer.zip")
        seeded.writeBytes(ByteArray(2048) { 0x50 })

        val server = SnapGuestRelayServer(
            sharedFabricDir = hostShareDir,
            downloadCacheDir = cacheDir,
            bindPort = 0
        )

        try {
            assertTrue(server.start())
            val port = server.actualPort

            // 1. Verify catalog size, required lowercase categories, targetOs, installHint, cached
            val (catCode, catBody) = httpCall(port, "GET", "/api/catalog")
            assertEquals(200, catCode)
            val pkgs = JSONObject(catBody).getJSONArray("packages")
            assertTrue("Expected >= 38 official packages, got ${pkgs.length()}", pkgs.length() >= 38)

            val byId = mutableMapOf<String, JSONObject>()
            val validCategories = setOf("drivers", "runtimes", "browsers", "utilities", "media")
            for (i in 0 until pkgs.length()) {
                val obj = pkgs.getJSONObject(i)
                val id = obj.getString("id")
                byId[id] = obj
                val cat = obj.getString("category")
                assertTrue("Category '$cat' for $id must be lowercase and valid", cat in validCategories)
                assertTrue("Missing targetOs for $id", obj.getString("targetOs").isNotBlank())
                assertTrue("Missing installHint for $id", obj.getString("installHint").isNotBlank())
            }

            val requiredIds = listOf(
                "vmware_tools_winxp_x86", "vmware_tools_winxp_x64",
                "vmware_tools_win7_x86", "vmware_tools_win7_x64", "vmware_tools_win10_x64",
                "virtio_win_xp", "virtio_win_0_1_173_9", "virtio_win_stable_iso",
                "drv_spice_guest_tools", "drv_qxl_wddm_dod", "drv_softgpu",
                "drv_mesa3d_x64", "drv_mesa3d_x86",
                "runtime_directx_jun2010", "vcredist_x64", "vcredist_x86",
                "supermium_x64", "supermium_x86", "r3dfox_x64",
                "app_notepadpp_x64", "app_notepadpp_x86",
                "app_sumatrapdf_x64", "app_sumatrapdf_x86",
                "app_openshell", "app_systeminformer", "app_procexp", "app_autoruns",
                "app_mpchc_x64", "app_mpchc_x86", "app_vlc_x64", "app_vlc_x86"
            )
            for (reqId in requiredIds) {
                assertTrue("Expected catalog package '$reqId'", byId.containsKey(reqId))
            }

            // Verify cached=true on pre-seeded ProcessExplorer.zip, false on uncached package
            val procexp = byId.getValue("app_procexp")
            assertTrue("Expected app_procexp cached=true", procexp.getBoolean("cached"))
            assertEquals(2048L, procexp.getLong("cachedBytes"))
            assertFalse("Expected app_autoruns cached=false", byId.getValue("app_autoruns").getBoolean("cached"))

            // 2. Strict HTTP 403 guards on /api/download
            val (unknownCode, _) = httpCall(port, "GET", "/api/download?id=not_in_allowlist")
            assertEquals(403, unknownCode)

            val (arbUrlCode, _) = httpCall(port, "GET", "/api/download?url=https://evil.example/payload.exe")
            assertEquals(403, arbUrlCode)

            val (httpUrlCode, _) = httpCall(port, "GET", "/api/download?url=http://packages.vmware.com/tools/foo.exe")
            assertEquals(403, httpUrlCode)

            // 3. HTTPS allowlist verification
            assertTrue(SnapGuestRelayServer.isAllowedDownloadUrl("https://www.spice-space.org/download/windows/spice-guest-tools/spice-guest-tools-latest.exe"))
            assertTrue(SnapGuestRelayServer.isAllowedDownloadUrl("https://download.sysinternals.com/files/ProcessExplorer.zip"))
            assertTrue(SnapGuestRelayServer.isAllowedDownloadUrl("https://download.microsoft.com/download/8/4/A/directx_Jun2010_redist.exe"))
            assertTrue(SnapGuestRelayServer.isAllowedDownloadUrl("https://get.videolan.org/vlc/3.0.21/win64/vlc-3.0.21-win64.zip"))
            assertTrue(SnapGuestRelayServer.isAllowedDownloadUrl("https://download.videolan.org/pub/videolan/vlc/3.0.21/win32/vlc-3.0.21-win32.zip"))
            assertFalse(SnapGuestRelayServer.isAllowedDownloadUrl("http://download.sysinternals.com/files/ProcessExplorer.zip"))
            assertFalse(SnapGuestRelayServer.isAllowedDownloadUrl("https://evil-github.com/org/repo/releases/app.exe"))
        } finally {
            server.stop()
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun guestStudioC11_contractsForHostSyncPciAutoFixAnti0x7bAndNiniteStore() {
        val repoRoot = generateSequence(File(".").absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "scripts/guest-helpers/snapvm_guest_studio/studio_common.h").isFile }
            ?: error("Could not locate repo root")
        val dir = File(repoRoot, "scripts/guest-helpers/snapvm_guest_studio")

        val commonH = File(dir, "studio_common.h").readText()
        assertTrue(commonH.contains("#define MAX_CATALOG_ITEMS 64"))
        assertTrue(commonH.contains("bool     isQxl;"))
        assertTrue(commonH.contains("bool     isUhci;"))
        assertTrue(commonH.contains("char     catalogPkgId[64];"))
        assertTrue(commonH.contains("bool     cached;"))
        assertTrue(commonH.contains("int      tcgCpuScore;"))
        assertTrue(commonH.contains("Pci_PrepVirtioBootAndZeroUhci"))
        assertTrue(commonH.contains("Relay_DownloadPackageVerified"))

        val relayC = File(dir, "relay_http.c").readText()
        assertTrue(relayC.contains("X-SnapVM-SHA256"))
        assertTrue(relayC.contains("#ifndef CALG_SHA_256"))
        assertTrue(relayC.contains("#define CALG_SHA_256 0x0000800c"))
        assertTrue(relayC.contains("#ifndef PROV_RSA_AES"))
        assertTrue(relayC.contains("#define PROV_RSA_AES 24"))
        assertFalse(relayC.contains("strncpy("))
        assertTrue(relayC.contains("Json_ExtractBool(seg, \"cached\""))
        assertTrue(relayC.contains("\"targetOs\""))
        assertTrue(relayC.contains("\"installHint\""))

        val osdC = File(dir, "hud_osd_tray.c").readText()
        assertTrue(osdC.contains("L\"Unlocked\""))
        assertTrue(osdC.contains("240"))

        val dashC = File(dir, "tab_dashboard.c").readText()
        assertTrue(dashC.contains("L\"Unlocked\""))
        assertTrue(dashC.contains("TCG Profile:"))
        assertTrue(dashC.contains("brs.tcgCpuScore"))

        val benchC = File(dir, "benchmark_d3d9.c").readText()
        assertTrue(benchC.contains("GetSystemInfo"))
        assertTrue(benchC.contains("__get_cpuid"))
        assertTrue(benchC.contains("Pci_HasUhciController()"))
        assertTrue(benchC.contains("MeasureTcgCpuScore"))

        val mainC = File(dir, "main.c").readText()
        assertTrue(mainC.contains("info.socTempC >= 79"))
        assertTrue(mainC.contains("60000u"))
        assertTrue(mainC.contains("L\"Unlocked\""))

        val pciC = File(dir, "pci_scanner.c").readText()
        assertFalse(pciC.contains("strncpy("))
        assertTrue(pciC.contains("VEN_15AD&DEV_0405"))
        assertTrue(pciC.contains("VEN_1B36&DEV_0100"))
        assertTrue(pciC.contains("VEN_1AF4"))
        assertTrue(pciC.contains("vmware_tools_winxp_x86"))
        assertTrue(pciC.contains("vmware_tools_win7_x64"))
        assertTrue(pciC.contains("vmware_tools_win10_x64"))
        assertTrue(pciC.contains("drv_spice_guest_tools"))
        assertTrue(pciC.contains("drv_qxl_wddm_dod"))
        assertTrue(pciC.contains("virtio_win_xp"))
        assertTrue(pciC.contains("virtio_win_0_1_173_9"))
        assertTrue(pciC.contains("virtio_win_stable_iso"))
        assertTrue(pciC.contains("pre_driver_autofix"))
        assertTrue(pciC.contains("pnputil /enum-drivers"))
        assertTrue(pciC.contains("Drv_EnsureServiceBootStart(L\"viostor\""))

        val drvC = File(dir, "tab_drivers.c").readText()
        assertFalse(drvC.contains("strncpy("))
        assertTrue(drvC.contains("Auto-Fix Missing Driver"))
        assertTrue(drvC.contains("Fix ALL Missing (Snapshot)"))
        assertTrue(drvC.contains("Prep VirtIO / Zero-UHCI"))
        assertTrue(drvC.contains("Detect & Install ALL (Auto)"))
        assertTrue(drvC.contains("Install DX + VC++"))
        assertTrue(drvC.contains("Device Manager"))
        assertTrue(drvC.contains("Export Report"))
        assertTrue(drvC.contains("PROGRESS_CLASSW"))
        assertTrue(drvC.contains("Pci_OneClickDetectAndInstallAll"))
        assertTrue(drvC.contains("Pci_ScanAllHardware"))
        assertTrue(drvC.contains("Pci_ExportHardwareReport"))
        assertTrue(drvC.contains("Drv_InstallRecommendedRuntimes"))
        assertTrue(drvC.contains("Drv_OpenDeviceManager"))
        assertTrue(drvC.contains("NM_DBLCLK"))
        assertTrue(drvC.contains("LVIF_PARAM"))

        val drvEngineC = File(dir, "drv_engine.c").readText()
        assertFalse(drvEngineC.contains("strncpy("))
        assertTrue(drvEngineC.contains("Drv_InstallAllInfsInTree"))
        assertTrue(drvEngineC.contains("SetupCopyOEMInfW"))
        assertTrue(drvEngineC.contains("Drv_InstallRecommendedRuntimes"))
        assertTrue(drvEngineC.contains("DXSETUP.exe"))
        assertTrue(drvEngineC.contains("Drv_OpenDeviceManager"))

        assertTrue(pciC.contains("VEN_1AF4&DEV_1050"))
        assertTrue(pciC.contains("VEN_1234&DEV_1111"))
        assertTrue(pciC.contains("Pci_ScanAllHardware"))
        assertTrue(pciC.contains("Pci_AutoFixDeviceWithProgress"))
        assertTrue(pciC.contains("Pci_OneClickDetectAndInstallAll"))
        assertTrue(pciC.contains("Pci_ExportHardwareReport"))
        assertTrue(pciC.contains("SnapVM_Hardware_Report.txt"))

        val buildYml = File(repoRoot, ".github/workflows/build.yml").readText()
        assertTrue(buildYml.contains("""call "%ROOT%AERO\SETUP_AERO.CMD""""))
        assertTrue(buildYml.contains("Launch SnapVM Guest Studio"))
        assertTrue(buildYml.contains("SnapVMStudio_x86.exe"))
        assertFalse(buildYml.contains("""call "%ROOT%SETUP_AERO.CMD""""))

        val tunerC = File(dir, "tab_tuner.c").readText()
        assertTrue(tunerC.contains("Prep VirtIO Boot & Zero-UHCI Drivers (Anti-0x7B Guard)"))
        assertTrue(tunerC.contains("Pci_PrepVirtioBootAndZeroUhci"))

        val storeC = File(dir, "tab_store.c").readText()
        assertTrue(storeC.contains("LVS_EX_CHECKBOXES"))
        assertTrue(storeC.contains("[Cached - Instant]"))
        assertTrue(storeC.contains("StoreBatchWorker"))
        assertTrue(storeC.contains("portable_zip"))
        assertTrue(storeC.contains("C:\\\\SnapVM_Apps"))
        assertTrue(storeC.contains("Drv_CreateDesktopShortcut"))
        assertTrue(storeC.contains("L\"Media\""))
        assertTrue(storeC.contains("L\"Runtimes\""))

        assertTrue(relayC.contains("Relay_GetClipboard"))
        assertTrue(relayC.contains("Relay_SetClipboard"))
        assertTrue(relayC.contains("/api/clipboard"))
        assertTrue(mainC.contains("CF_UNICODETEXT"))
        assertTrue(mainC.contains("SyncClipboardTick()"))
        assertTrue(mainC.contains("g_app.clipboardSyncEnabled = true;"))
        val hsC = File(dir, "tab_hostshare.c").readText()
        assertTrue(hsC.contains("DragAcceptFiles(hwnd, TRUE)"))
        assertTrue(hsC.contains("case WM_DROPFILES:"))
        assertTrue(hsC.contains("Studio_PushClipboardToAndroid"))
        assertTrue(hsC.contains("Studio_PullClipboardFromAndroid"))
    }

    @Test
    fun relayServer_clipboardSyncRoundTripPlainTextJsonAndSizeGuard() {
        val tempRoot = Files.createTempDirectory("snapvm_relay_clip_test").toFile()
        val hostShareDir = File(tempRoot, "hostshare").apply { mkdirs() }
        val cacheDir = File(tempRoot, "cache").apply { mkdirs() }
        var hostClip = "Hello from SM-S936U"
        val receivedOnHost = mutableListOf<String>()

        val server = SnapGuestRelayServer(
            sharedFabricDir = hostShareDir,
            downloadCacheDir = cacheDir,
            bindPort = 0,
            clipboardProvider = { hostClip },
            clipboardSetter = { text ->
                receivedOnHost.add(text)
                hostClip = text
                true
            }
        )
        try {
            assertTrue(server.start())
            val port = server.actualPort

            // 1. Initial GET pulls live Android clipboard and bumps seq
            val (get1Code, get1Body) = httpCall(port, "GET", "/api/clipboard")
            assertEquals(200, get1Code)
            val get1 = JSONObject(get1Body)
            assertEquals("Hello from SM-S936U", get1.getString("text"))
            val seq1 = get1.getLong("seq")
            assertTrue(seq1 >= 1L)

            // 2. Guest POSTs raw text/plain -> updates host callback & advances seq
            val (postPlainCode, postPlainBody) = httpCall(
                port, "POST", "/api/clipboard",
                "Copied in Windows 11".toByteArray(StandardCharsets.UTF_8),
                "text/plain; charset=utf-8"
            )
            assertEquals(200, postPlainCode)
            val seq2 = JSONObject(postPlainBody).getLong("seq")
            assertTrue(seq2 > seq1)
            assertEquals("Copied in Windows 11", hostClip)
            assertEquals(listOf("Copied in Windows 11"), receivedOnHost)

            // 3. Guest POSTs JSON {"text": "..."} with Unicode
            val jsonPayload = JSONObject().put("text", "Rural ERides \u2022 240Hz").toString()
            val (postJsonCode, postJsonBody) = httpCall(
                port, "POST", "/api/clipboard",
                jsonPayload.toByteArray(StandardCharsets.UTF_8),
                "application/json"
            )
            assertEquals(200, postJsonCode)
            assertTrue(JSONObject(postJsonBody).getLong("seq") > seq2)
            assertEquals("Rural ERides \u2022 240Hz", hostClip)

            // 4. Oversized payload (>256 KiB) rejected with HTTP 413
            val tooBig = ByteArray(260 * 1024) { 'A'.code.toByte() }
            val (bigCode, _) = httpCall(port, "POST", "/api/clipboard", tooBig, "text/plain")
            assertEquals(413, bigCode)
        } finally {
            server.stop()
            tempRoot.deleteRecursively()
        }
    }
}
