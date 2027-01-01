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
}
