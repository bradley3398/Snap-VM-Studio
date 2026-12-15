package com.ruralerides.snapvm

import com.ruralerides.snapvm.engine.WineAppProfileOverride
import com.ruralerides.snapvm.engine.WineAppProfileStore
import com.ruralerides.snapvm.engine.WineBrowserRoot
import com.ruralerides.snapvm.engine.WineContainerConfigStore
import com.ruralerides.snapvm.engine.WineDxWrapperOption
import com.ruralerides.snapvm.engine.WinePrefixFileBrowser
import com.ruralerides.snapvm.engine.WinePrefixSnapshotHelper
import com.ruralerides.snapvm.engine.WineProcessInspector
import com.ruralerides.snapvm.engine.WineShortcutPin
import com.ruralerides.snapvm.engine.WineShortcutStore
import com.ruralerides.snapvm.engine.WinlatorBox64Preset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WineStudioAdvancedFeaturesTest {

    private fun createTempRoot(prefix: String): File =
        Files.createTempDirectory(prefix).toFile()

    private fun cleanupSymlinkSafe(dir: File) {
        WineContainerConfigStore.deleteDirectorySymlinkSafe(dir)
    }

    @Test
    fun shortcutStore_pinsDeduplicatesPersistsAndUnpins() {
        val filesDir = createTempRoot("snapvm_shortcuts_")
        try {
            val pin1 = WineShortcutPin(
                id = "pin_notepad",
                title = "Notepad++",
                guestCommand = """C:\Program Files\Notepad++\notepad++.exe""",
                sourceLabel = "Program Files",
                category = "Editors"
            )
            val pin2 = WineShortcutPin(
                id = "pin_7zip",
                title = "7-Zip",
                guestCommand = """E:\7zFM.exe""",
                sourceLabel = "E:\\",
                category = "Tools"
            )

            WineShortcutStore.pinShortcut(filesDir, containerId = 7, pin = pin1)
            WineShortcutStore.pinShortcut(filesDir, containerId = 7, pin = pin2)
            // Duplicate command with different case & ID should replace previous pin rather than duplicating
            WineShortcutStore.pinShortcut(
                filesDir,
                containerId = 7,
                pin = pin1.copy(id = "pin_notepad_v2", title = "Notepad++ Pro", guestCommand = """c:\program files\notepad++\notepad++.exe""")
            )

            val loaded = WineShortcutStore.loadPinnedShortcuts(filesDir, containerId = 7)
            assertEquals(2, loaded.size)
            assertEquals("Notepad++ Pro", loaded.first().title)
            assertEquals("7-Zip", loaded[1].title)

            val afterUnpin = WineShortcutStore.unpinShortcut(filesDir, containerId = 7, pinIdOrCommand = "pin_7zip")
            assertEquals(1, afterUnpin.size)
            assertEquals("Notepad++ Pro", afterUnpin.first().title)
        } finally {
            cleanupSymlinkSafe(filesDir)
        }
    }

    @Test
    fun shortcutStore_parsesLnkDiscoversAppsAndCreatesDesktopBat() {
        val prefixDir = createTempRoot("snapvm_discover_")
        try {
            val snapApps = File(prefixDir, "drive_c/SnapVM_Apps").apply { mkdirs() }
            val desktopDir = File(prefixDir, "drive_c/users/Public/Desktop").apply { mkdirs() }
            val progDir = File(prefixDir, "drive_c/Program Files/DemoApp").apply { mkdirs() }

            File(snapApps, "Installer.exe").writeBytes(byteArrayOf(0x4D, 0x5A))
            File(progDir, "demo.exe").writeBytes(byteArrayOf(0x4D, 0x5A))
            File(progDir, "uninstall.exe").writeBytes(byteArrayOf(0x4D, 0x5A))

            // Synthetic ASCII .lnk
            val asciiLnk = File(desktopDir, "AsciiApp.lnk")
            asciiLnk.writeBytes(
                byteArrayOf(0x4C, 0x00, 0x00, 0x00) +
                    """C:\Program Files\DemoApp\demo.exe""".toByteArray(StandardCharsets.ISO_8859_1) +
                    byteArrayOf(0x00)
            )
            assertEquals("""C:\Program Files\DemoApp\demo.exe""", WineShortcutStore.parseWindowsLnkTarget(asciiLnk))

            // Synthetic UTF-16LE .lnk
            val utf16Lnk = File(desktopDir, "UnicodeApp.lnk")
            utf16Lnk.writeBytes(
                byteArrayOf(0x4C, 0x00, 0x00, 0x00) +
                    """E:\Tools\runner.exe""".toByteArray(StandardCharsets.UTF_16LE) +
                    byteArrayOf(0x00, 0x00)
            )
            assertEquals("""E:\Tools\runner.exe""", WineShortcutStore.parseWindowsLnkTarget(utf16Lnk))

            val discovered = WineShortcutStore.discoverPrefixShortcuts(prefixDir)
            val cmds = discovered.map { it.guestCommand }
            assertTrue(cmds.contains("""E:\Installer.exe"""))
            assertTrue(cmds.contains("""C:\Program Files\DemoApp\demo.exe"""))
            assertTrue(cmds.contains("""E:\Tools\runner.exe"""))
            assertFalse(cmds.any { it.endsWith("uninstall.exe", ignoreCase = true) })

            val bat = WineShortcutStore.createDesktopBatShortcut(prefixDir, "My Game", """C:\Games\game.exe""")
            assertNotNull(bat)
            assertTrue(bat!!.isFile)
            assertTrue(bat.readText().contains("""start "" "C:\Games\game.exe""""))
        } finally {
            cleanupSymlinkSafe(prefixDir)
        }
    }

    @Test
    fun processInspector_listsMatchingPrefixProcessesAndExcludesUnrelated() {
        val root = createTempRoot("snapvm_proc_")
        try {
            val prefixA = File(root, "wine_prefix_vm_1").apply { mkdirs() }
            val prefixB = File(root, "wine_prefix_vm_2").apply { mkdirs() }
            val fakeProc = File(root, "proc").apply { mkdirs() }

            // Matching user app in prefixA
            val pidApp = File(fakeProc, "41020").apply { mkdirs() }
            File(pidApp, "cmdline").writeBytes("libbox64.so\u0000/bin/wine\u0000C:\\Apps\\game.exe\u0000".toByteArray())
            File(pidApp, "environ").writeBytes("HOME=/data\u0000WINEPREFIX=${prefixA.absolutePath}\u0000".toByteArray())
            File(pidApp, "status").writeText("Name:\tgame.exe\nState:\tR (running)\nThreads:\t6\nVmRSS:\t204800 kB\n")

            // Matching core wineserver in prefixA
            val pidSrv = File(fakeProc, "41001").apply { mkdirs() }
            File(pidSrv, "cmdline").writeBytes("/data/wine/bin/wineserver\u0000-p\u0000".toByteArray())
            File(pidSrv, "environ").writeBytes("WINEPREFIX=${prefixA.absolutePath}\u0000".toByteArray())
            File(pidSrv, "status").writeText("Name:\twineserver\nState:\tS (sleeping)\nThreads:\t1\nVmRSS:\t16384 kB\n")

            // Unrelated Wine container (prefixB) — must be excluded
            val pidOther = File(fakeProc, "42000").apply { mkdirs() }
            File(pidOther, "cmdline").writeBytes("/bin/wine\u0000notepad.exe\u0000".toByteArray())
            File(pidOther, "environ").writeBytes("WINEPREFIX=${prefixB.absolutePath}\u0000".toByteArray())
            File(pidOther, "status").writeText("Name:\tnotepad.exe\nState:\tS (sleeping)\nThreads:\t2\nVmRSS:\t32768 kB\n")

            val found = WineProcessInspector.listPrefixProcesses(prefixA, procRoot = fakeProc)
            assertEquals(2, found.size)
            // Non-core apps sort ahead of core daemons
            assertEquals(41020, found[0].pid)
            assertEquals("game.exe", found[0].imageName)
            assertEquals(200, found[0].rssMb)
            assertEquals(6, found[0].threads)
            assertEquals("R", found[0].stateCode)
            assertFalse(found[0].isCoreDaemon)

            assertEquals(41001, found[1].pid)
            assertEquals("wineserver", found[1].imageName)
            assertEquals(16, found[1].rssMb)
            assertTrue(found[1].isCoreDaemon)
        } finally {
            cleanupSymlinkSafe(root)
        }
    }

    @Test
    fun appProfileStore_persistsMatchesEnvAndWritesUserRegIdempotently() {
        val root = createTempRoot("snapvm_profiles_")
        try {
            val filesDir = File(root, "files").apply { mkdirs() }
            val prefixDir = File(root, "prefix").apply { mkdirs() }

            val profile = WineAppProfileOverride(
                executableKey = """C:\Games\SkyGame.EXE""",
                displayName = "SkyGame",
                dpiScale = 144,
                resolution = "1280x720",
                box64Preset = WinlatorBox64Preset.PERFORMANCE,
                dxWrapper = WineDxWrapperOption.DXVK_GPLASYNC,
                fpsLimit = 60,
                extraEnvVars = mapOf("DXVK_HUD" to "fps")
            )

            WineAppProfileStore.upsertProfile(filesDir, containerId = 3, profile = profile)
            val loaded = WineAppProfileStore.loadProfiles(filesDir, containerId = 3)
            assertEquals(1, loaded.size)
            assertEquals("skygame.exe", loaded.first().executableKey)

            val matched = WineAppProfileStore.findOverrideForCommand(
                loaded,
                """wine "C:\Games\SkyGame.exe" --windowed"""
            )
            assertNotNull(matched)
            assertEquals(144, matched!!.dpiScale)

            val env = mutableMapOf("WINEDLLOVERRIDES" to "mscoree=d")
            WineAppProfileStore.applyProfileToLaunchEnv(env, matched)
            assertEquals("60", env["DXVK_FRAME_RATE"])
            assertEquals("144", env["SNAPVM_APP_DPI"])
            assertEquals("1280x720", env["SNAPVM_APP_RES"])
            assertEquals("fps", env["DXVK_HUD"])
            assertTrue(env["WINEDLLOVERRIDES"].orEmpty().contains("mscoree=d"))
            assertTrue(env["WINEDLLOVERRIDES"].orEmpty().contains(WineDxWrapperOption.DXVK_GPLASYNC.dllOverrides))

            // Seed healthy post-boot Wine prefix registries (zero pre-boot .reg write invariant)
            File(prefixDir, "system.reg").writeText(
                "WINE REGISTRY Version 2\n#arch=win64\n" + ";pad\n".repeat(12_000)
            )
            File(prefixDir, "user.reg").writeText("WINE REGISTRY Version 2\n#arch=win64\n")

            // Apply twice to verify idempotent replacement of SNAPVM_APP_PROFILES block
            assertTrue(WineAppProfileStore.applyProfilesToUserReg(prefixDir, loaded))
            assertTrue(WineAppProfileStore.applyProfilesToUserReg(prefixDir, loaded))
            val regText = File(prefixDir, "user.reg").readText()
            assertEquals(1, regText.split("SNAPVM_APP_PROFILES_BEGIN").size - 1)
            assertTrue(regText.contains("""[Software\\Wine\\AppDefaults\\skygame.exe\\X11 Driver]"""))
            assertTrue(regText.contains(""""Desktop"="1280x720""""))
            assertTrue(regText.contains("""[Software\\Wine\\AppDefaults\\skygame.exe\\Fonts]"""))
            assertTrue(regText.contains(""""LogPixels"=dword:00000090"""))

            val afterDelete = WineAppProfileStore.deleteProfile(filesDir, containerId = 3, executableKey = "SkyGame.EXE")
            assertTrue(afterDelete.isEmpty())
        } finally {
            cleanupSymlinkSafe(root)
        }
    }

    @Test
    fun fileBrowser_enforcesRootSandboxTransfersAndDeletesSafely() {
        val root = createTempRoot("snapvm_browser_")
        try {
            val filesDir = File(root, "files").apply { mkdirs() }
            val prefixDir = File(root, "prefix").apply { mkdirs() }

            val driveE = WinePrefixFileBrowser.resolveRootDir(filesDir, prefixDir, WineBrowserRoot.DRIVE_E)
            assertTrue(driveE.isDirectory)

            // Path traversal outside root must be rejected
            val outsideFile = File(root, "secret.txt").apply { writeText("outside") }
            assertFalse(WinePrefixFileBrowser.isWithinRoot(driveE, outsideFile))
            assertFalse(WinePrefixFileBrowser.deleteEntrySafely(driveE, outsideFile))
            assertTrue(outsideFile.exists())
            // Root itself must never be deletable
            assertFalse(WinePrefixFileBrowser.deleteEntrySafely(driveE, driveE))

            val sub = WinePrefixFileBrowser.createSubfolder(driveE, "Tools")
            assertNotNull(sub)
            assertEquals("""E:\Tools""", WinePrefixFileBrowser.toWindowsPath(driveE, sub!!, WineBrowserRoot.DRIVE_E))

            val payload = "hello-wine-binary".toByteArray(StandardCharsets.UTF_8)
            val imported = WinePrefixFileBrowser.importFromStream(sub, "../evil/tool.exe", ByteArrayInputStream(payload))
            assertNotNull(imported)
            assertEquals("_evil_tool.exe", imported!!.name)

            val entries = WinePrefixFileBrowser.listDirectory(driveE, sub, WineBrowserRoot.DRIVE_E)
            assertEquals(1, entries.size)
            assertTrue(entries.first().isLaunchable)
            assertEquals("""E:\Tools\_evil_tool.exe""", entries.first().windowsPath)

            val exportedOut = ByteArrayOutputStream()
            assertTrue(WinePrefixFileBrowser.exportToStream(imported, exportedOut))
            assertEquals("hello-wine-binary", exportedOut.toString(StandardCharsets.UTF_8.name()))

            assertNull(WinePrefixFileBrowser.sanitizeFileName(".."))
            assertTrue(WinePrefixFileBrowser.deleteEntrySafely(driveE, sub))
            assertFalse(sub.exists())
        } finally {
            cleanupSymlinkSafe(root)
        }
    }

    @Test
    fun snapshotHelper_createsRestoresAndClonesWithoutFollowingSymlinks() {
        val root = createTempRoot("snapvm_snapclone_")
        try {
            val filesDir = File(root, "files").apply { mkdirs() }
            val srcPrefix = File(filesDir, "wine_prefix_vm_10").apply { mkdirs() }
            val dstPrefix = File(filesDir, "wine_prefix_vm_11")

            File(srcPrefix, "system.reg").writeText("WINE REGISTRY Version 2\n[System]\n")
            val appFile = File(srcPrefix, "drive_c/SnapVM_Apps/app.exe").apply {
                parentFile?.mkdirs()
                writeText("MZ-test-payload")
            }
            // Also seed dosdevices with real symlinks including z: -> / to verify symlink safety
            WineContainerConfigStore.ensureWineDosDevices(filesDir, srcPrefix)
            assertTrue(Files.isSymbolicLink(File(srcPrefix, "dosdevices/z:").toPath()))

            // Seed shortcuts & profiles for container 10
            WineShortcutStore.pinShortcut(
                filesDir,
                10,
                WineShortcutPin(id = "p1", title = "App", guestCommand = """E:\app.exe""")
            )
            WineAppProfileStore.upsertProfile(
                filesDir,
                10,
                WineAppProfileOverride(executableKey = "app.exe", displayName = "App", dpiScale = 120)
            )

            val usage = WinePrefixSnapshotHelper.calculatePrefixDiskUsageBytes(srcPrefix)
            assertTrue(usage >= appFile.length())

            // Create snapshot (even if filesDir == srcPrefix, prefix_snapshots is excluded)
            val snapshot = WinePrefixSnapshotHelper.createSnapshot(filesDir, containerId = 10, prefixDir = srcPrefix)
            assertNotNull(snapshot)
            assertTrue(snapshot!!.length() > 0L)

            // Export + import roundtrip
            val exported = ByteArrayOutputStream()
            assertTrue(WinePrefixSnapshotHelper.exportSnapshotToStream(snapshot, exported))
            val imported = WinePrefixSnapshotHelper.importSnapshotFromStream(
                filesDir,
                containerId = 10,
                input = ByteArrayInputStream(exported.toByteArray())
            )
            assertNotNull(imported)
            assertEquals(snapshot.length(), imported!!.length())

            // Clone container 10 -> 11
            val cloned = WinePrefixSnapshotHelper.clonePrefixDirectory(
                filesDir = filesDir,
                sourceContainerId = 10,
                sourcePrefixDir = srcPrefix,
                targetContainerId = 11,
                targetPrefixDir = dstPrefix
            )
            assertTrue(cloned)
            assertTrue(File(dstPrefix, "system.reg").isFile)
            assertEquals("MZ-test-payload", File(dstPrefix, "drive_c/SnapVM_Apps/app.exe").readText())
            assertTrue(Files.isSymbolicLink(File(dstPrefix, "dosdevices/c:").toPath()))
            assertEquals(1, WineShortcutStore.loadPinnedShortcuts(filesDir, 11).size)
            assertEquals(1, WineAppProfileStore.loadProfiles(filesDir, 11).size)

            // Mutate srcPrefix and restore from snapshot
            appFile.writeText("CORRUPTED")
            assertTrue(
                WinePrefixSnapshotHelper.restoreSnapshotWithFilesDir(
                    filesDir = filesDir,
                    containerId = 10,
                    prefixDir = srcPrefix,
                    snapshotFile = snapshot
                )
            )
            assertEquals("MZ-test-payload", File(srcPrefix, "drive_c/SnapVM_Apps/app.exe").readText())
            assertTrue(Files.isSymbolicLink(File(srcPrefix, "dosdevices/e:").toPath()))
        } finally {
            cleanupSymlinkSafe(root)
        }
    }

    @Test
    fun wineEnvironmentExpansion_testsThemesPerformanceHubSkinsAndSync() {
        val theme = com.ruralerides.snapvm.engine.WindowTitlebarTheme.WIN7_AERO
        assertEquals("Windows 7 Aero Glass", theme.displayName)
        assertTrue(theme.isGlass)

        val perfConfig = com.ruralerides.snapvm.engine.WinePerformanceConfig(dynarecBigBlock = 2, dxvkHud = "fps")
        val env = mutableMapOf<String, String>()
        com.ruralerides.snapvm.engine.WinePerformanceManager.applyToEnvironment(perfConfig, env)
        assertEquals("1", env["BOX64_DYNAREC"])
        assertEquals("fps", env["DXVK_HUD"])

        val catalogItems = com.ruralerides.snapvm.engine.WineSoftwareHubCatalog.items
        assertTrue(catalogItems.isNotEmpty())
        assertTrue(catalogItems.any { it.id == "notepad_plus_plus" })

        val skin = com.ruralerides.snapvm.engine.GamepadSkin.CYBERPUNK
        assertEquals("Cyberpunk Neo", skin.displayName)

        val hostFolder = com.ruralerides.snapvm.engine.WineFileSyncManager.getSharedHostFolder()
        assertNotNull(hostFolder)
    }
}

