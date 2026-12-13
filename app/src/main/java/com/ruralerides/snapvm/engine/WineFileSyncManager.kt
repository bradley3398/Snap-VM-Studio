package com.ruralerides.snapvm.engine

import android.content.Context
import android.os.Environment
import java.io.File

object WineFileSyncManager {

    fun getSharedHostFolder(): File {
        val dir = File(Environment.getExternalStorageDirectory(), "SnapVM_Shared")
        if (!dir.exists()) {
            runCatching { dir.mkdirs() }
        }
        return dir
    }

    fun syncHostToWine(prefixDir: File): Int {
        val hostDir = getSharedHostFolder()
        if (!hostDir.isDirectory) return 0
        val wineE = File(prefixDir, "drive_c/SnapVM_Apps")
        if (!wineE.exists()) {
            runCatching { wineE.mkdirs() }
        }
        var syncedCount = 0
        hostDir.listFiles()?.forEach { file ->
            if (file.isFile) {
                val dest = File(wineE, file.name)
                if (!dest.exists() || file.lastModified() > dest.lastModified()) {
                    runCatching {
                        file.copyTo(dest, overwrite = true)
                        syncedCount++
                    }
                }
            }
        }
        return syncedCount
    }

    fun syncWineToHost(prefixDir: File): Int {
        val wineE = File(prefixDir, "drive_c/SnapVM_Apps")
        val hostDir = getSharedHostFolder()
        if (!wineE.isDirectory || !hostDir.isDirectory) return 0
        var syncedCount = 0
        wineE.listFiles()?.forEach { file ->
            if (file.isFile && !file.name.endsWith(".lnk", true)) {
                val dest = File(hostDir, file.name)
                if (!dest.exists() || file.lastModified() > dest.lastModified()) {
                    runCatching {
                        file.copyTo(dest, overwrite = true)
                        syncedCount++
                    }
                }
            }
        }
        return syncedCount
    }
}
