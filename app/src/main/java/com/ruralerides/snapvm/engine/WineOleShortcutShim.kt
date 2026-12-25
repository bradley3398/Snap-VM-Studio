package com.ruralerides.snapvm.engine

import java.io.File

object WineOleShortcutShim {

    fun applyDllOverrides(envMap: MutableMap<String, String>) {
        val existing = envMap["WINEDLLOVERRIDES"] ?: ""
        envMap["WINEDLLOVERRIDES"] = WineEngineFutureGuard.appendOverrideEntries(
            existing,
            "ole32=b;shell32=b"
        )
    }

    fun suppressOleErrorsInRegistry(prefixDir: File) {
        if (!WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) return
        val userReg = File(prefixDir, "user.reg")
        if (!userReg.isFile || userReg.length() == 0L) return
        ContainerLockManager.withSyncPrefixLock(prefixDir) {
            runCatching {
                val lines = userReg.readText(Charsets.UTF_8).lines().toMutableList()
                val targetHeader = "[Software\\\\Wine\\\\DllOverrides]"
                val sectionIdx = lines.indexOfFirst {
                    val t = it.trim()
                    t.startsWith(targetHeader, ignoreCase = true) ||
                        t.startsWith("[Software\\Wine\\DllOverrides]", ignoreCase = true)
                }
                val requiredEntries = linkedMapOf(
                    "ole32" to "\"ole32\"=\"builtin\"",
                    "shell32" to "\"shell32\"=\"builtin\""
                )
                var changed = false
                if (sectionIdx < 0) {
                    if (lines.isNotEmpty() && lines.last().isNotBlank()) lines.add("")
                    val epoch = System.currentTimeMillis() / 1000L
                    lines.add("$targetHeader $epoch")
                    requiredEntries.values.forEach { lines.add(it) }
                    changed = true
                } else {
                    var endIdx = sectionIdx + 1
                    val foundKeys = mutableSetOf<String>()
                    while (endIdx < lines.size && !lines[endIdx].trim().startsWith("[")) {
                        val trimmed = lines[endIdx].trim()
                        for ((k, expectedLine) in requiredEntries) {
                            if (trimmed.startsWith("\"$k\"=", ignoreCase = true)) {
                                foundKeys.add(k)
                                if (trimmed != expectedLine) {
                                    lines[endIdx] = expectedLine
                                    changed = true
                                }
                            }
                        }
                        endIdx++
                    }
                    var insertAt = endIdx
                    while (insertAt > sectionIdx + 1 && lines[insertAt - 1].isBlank()) {
                        insertAt--
                    }
                    for ((k, expectedLine) in requiredEntries) {
                        if (k !in foundKeys) {
                            lines.add(insertAt, expectedLine)
                            insertAt++
                            changed = true
                        }
                    }
                }
                if (changed) {
                    val updated = lines.joinToString("\n").trimEnd() + "\n"
                    ContainerLockManager.unlinkBeforeWrite(userReg)
                    ContainerLockManager.atomicWriteText(userReg, updated, Charsets.UTF_8)
                }
            }
        }
        disableUnsupportedAndroidDriversInSystemReg(prefixDir)
    }

    /**
     * Marks unsupported Android kernel-driver services (`winebth`, `bthserv`) as `Start=4`
     * (`SERVICE_DISABLED`) in `system.reg` (inserting `ControlSet001\\Services\\winebth` if not
     * yet present) so `services.exe`/`ntoskrnl.exe` never fails
     * `ZwLoadDriver(...\\Services\\winebth): c00000e5` when BlueZ D-Bus is absent on Android.
     */
    fun disableUnsupportedAndroidDriversInSystemReg(prefixDir: File): Boolean {
        if (!WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) return false
        val sysReg = File(prefixDir, "system.reg")
        if (!sysReg.isFile || sysReg.length() < 1024L) return false
        var updatedAny = false
        ContainerLockManager.withSyncPrefixLock(prefixDir) {
            runCatching {
                val lines = sysReg.readText(Charsets.UTF_8).lines().toMutableList()
                val targetSections = setOf(
                    "system\\controlset001\\services\\winebth",
                    "system\\controlset002\\services\\winebth",
                    "system\\currentcontrolset\\services\\winebth",
                    "system\\controlset001\\services\\bthserv",
                    "system\\controlset002\\services\\bthserv",
                    "system\\currentcontrolset\\services\\bthserv",
                    "system\\controlset001\\services\\wineusb",
                    "system\\controlset002\\services\\wineusb",
                    "system\\currentcontrolset\\services\\wineusb"
                )
                var foundControlSet001WineBth = false
                var foundControlSet001WineUsb = false
                var i = 0
                while (i < lines.size) {
                    val trimmed = lines[i].trim()
                    if (trimmed.startsWith("[") && trimmed.contains("]")) {
                        val secName = trimmed
                            .substringAfter("[")
                            .substringBefore("]")
                            .trim()
                            .lowercase()
                            .replace("\\\\", "\\")
                        if (secName == "system\\controlset001\\services\\winebth") {
                            foundControlSet001WineBth = true
                        }
                        if (secName == "system\\controlset001\\services\\wineusb") {
                            foundControlSet001WineUsb = true
                        }
                        if (secName in targetSections) {
                            var j = i + 1
                            var foundStart = false
                            var foundErrorControl = false
                            while (j < lines.size && !lines[j].trim().startsWith("[")) {
                                val t = lines[j].trim()
                                if (t.startsWith("\"Start\"=", ignoreCase = true)) {
                                    foundStart = true
                                    if (!t.equals("\"Start\"=dword:00000004", ignoreCase = true)) {
                                        lines[j] = "\"Start\"=dword:00000004"
                                        updatedAny = true
                                    }
                                } else if (t.startsWith("\"ErrorControl\"=", ignoreCase = true)) {
                                    foundErrorControl = true
                                    if (!t.equals("\"ErrorControl\"=dword:00000000", ignoreCase = true)) {
                                        lines[j] = "\"ErrorControl\"=dword:00000000"
                                        updatedAny = true
                                    }
                                }
                                j++
                            }
                            if (!foundStart) {
                                lines.add(i + 1, "\"Start\"=dword:00000004")
                                updatedAny = true
                                j++
                            }
                            if (!foundErrorControl) {
                                lines.add(i + 1, "\"ErrorControl\"=dword:00000000")
                                updatedAny = true
                                j++
                            }
                            i = j
                            continue
                        }
                    }
                    i++
                }
                if (!foundControlSet001WineBth) {
                    val epoch = System.currentTimeMillis() / 1000L
                    lines.add("")
                    lines.add("[System\\\\ControlSet001\\\\Services\\\\winebth] $epoch")
                    lines.add("\"ErrorControl\"=dword:00000000")
                    lines.add("\"ImagePath\"=\"system32\\\\\\\\drivers\\\\\\\\winebth.sys\"")
                    lines.add("\"Start\"=dword:00000004")
                    lines.add("\"Type\"=dword:00000001")
                    updatedAny = true
                }
                if (!foundControlSet001WineUsb) {
                    val epoch = System.currentTimeMillis() / 1000L
                    lines.add("")
                    lines.add("[System\\\\ControlSet001\\\\Services\\\\wineusb] $epoch")
                    lines.add("\"ErrorControl\"=dword:00000000")
                    lines.add("\"ImagePath\"=\"system32\\\\\\\\drivers\\\\\\\\wineusb.sys\"")
                    lines.add("\"Start\"=dword:00000004")
                    lines.add("\"Type\"=dword:00000001")
                    updatedAny = true
                }
                if (updatedAny) {
                    val out = lines.joinToString("\n").trimEnd() + "\n"
                    ContainerLockManager.unlinkBeforeWrite(sysReg)
                    ContainerLockManager.atomicWriteText(sysReg, out, Charsets.UTF_8)
                }
            }
        }
        return updatedAny
    }
}
