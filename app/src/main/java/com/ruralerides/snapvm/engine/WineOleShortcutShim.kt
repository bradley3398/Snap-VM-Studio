package com.ruralerides.snapvm.engine

import java.io.File

object WineOleShortcutShim {

    fun applyDllOverrides(envMap: MutableMap<String, String>) {
        val existing = envMap["WINEDLLOVERRIDES"] ?: ""
        val needed = "ole32=native,builtin;shell32=native,builtin"
        if (!existing.contains("ole32=")) {
            envMap["WINEDLLOVERRIDES"] = if (existing.isBlank()) needed else "$existing;$needed"
        }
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
                    "ole32" to "\"ole32\"=\"native,builtin\"",
                    "shell32" to "\"shell32\"=\"native,builtin\""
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
    }
}
