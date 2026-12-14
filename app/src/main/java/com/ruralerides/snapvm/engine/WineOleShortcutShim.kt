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
        runCatching {
            val content = userReg.readText(Charsets.UTF_8)
            if (!content.contains("OleErrorSuppress")) {
                val patch = "\n[Software\\\\Wine\\\\DllOverrides]\n" +
                    "\"ole32\"=\"native,builtin\"\n" +
                    "\"shell32\"=\"native,builtin\"\n"
                userReg.appendText(patch)
            }
        }
    }
}
