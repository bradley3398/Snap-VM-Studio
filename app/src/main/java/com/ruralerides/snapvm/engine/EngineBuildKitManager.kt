package com.ruralerides.snapvm.engine

import android.content.Context
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Manages required files, build kits, ROM directories, and starter configurations for
 * 86Box, PCem, DOSBox-X, and Wine / Box64 userspace environments.
 */
object EngineBuildKitManager {

    const val SCRIPT_86BOX_BUILD = "build_86box_arm64.sh"
    const val SCRIPT_DOSBOX_X_BUILD = "build_dosbox_x_arm64.sh"
    const val SCRIPT_WINE_ROOTFS_SETUP = "setup_wine_rootfs.sh"

    /**
     * Initializes all required directory structures and bundles executable NDK build scripts
     * under `filesDir/build_kits/` so users can compile 86Box/DOSBox-X in Termux or import binaries.
     */
    fun ensureAllBuildKits(context: Context) {
        val kitsDir = File(context.filesDir, "build_kits").apply { mkdirs() }

        // 1. 86Box ARM64 NDK CMake build recipe (16 KB page-size safe)
        val script86Box = File(kitsDir, SCRIPT_86BOX_BUILD)
        if (!script86Box.exists()) {
            script86Box.writeText(
                """
                #!/bin/bash
                set -e
                echo "=========================================================="
                echo " SnapVM Studio • 86Box ARM64 NDK Compiler"
                echo " 16 KB Page-Size Safe (-Wl,-z,max-page-size=16384)"
                echo "=========================================================="

                if [ -z "${'$'}ANDROID_NDK_HOME" ] && [ -n "${'$'}ANDROID_NDK" ]; then
                    export ANDROID_NDK_HOME="${'$'}ANDROID_NDK"
                fi
                if [ -z "${'$'}ANDROID_NDK_HOME" ]; then
                    echo "WARNING: ANDROID_NDK_HOME not set. Using Termux / local clang toolchain..."
                fi

                git clone --depth 1 https://github.com/86Box/86Box.git
                cd 86Box
                cmake -B build-android -G Ninja \
                  -DCMAKE_TOOLCHAIN_FILE="${'$'}ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake" \
                  -DANDROID_ABI=arm64-v8a \
                  -DANDROID_PLATFORM=android-28 \
                  -DCMAKE_BUILD_TYPE=Release \
                  -DQT=OFF \
                  -DVNC=ON \
                  -DNEW_DYNAREC=ON \
                  -DDISCORD=OFF \
                  -DFLUIDSYNTH=OFF \
                  -DMUNT=OFF \
                  -DSOUNDCANVAS=OFF \
                  -DCMAKE_EXE_LINKER_FLAGS="-Wl,-z,max-page-size=16384"

                cmake --build build-android -j$(nproc)
                echo "SUCCESS: 86Box built at build-android/src/86Box (copy as lib86box.so)"
                """.trimIndent() + "\n",
                StandardCharsets.UTF_8
            )
            script86Box.setExecutable(true)
        }

        // 2. DOSBox-X Termux / NDK build & install recipe
        val scriptDosbox = File(kitsDir, SCRIPT_DOSBOX_X_BUILD)
        if (!scriptDosbox.exists()) {
            scriptDosbox.writeText(
                """
                #!/bin/bash
                set -e
                echo "=========================================================="
                echo " SnapVM Studio • DOSBox-X Termux / NDK Build Kit"
                echo "=========================================================="

                if command -v pkg &> /dev/null; then
                    echo "Installing DOSBox-X via Termux X11 repository..."
                    pkg install -y x11-repo
                    pkg install -y dosbox-x
                    which dosbox-x
                    echo "DOSBox-X is installed and ready in Termux!"
                else
                    echo "Building DOSBox-X from source via NDK..."
                    git clone --depth 1 https://github.com/joncampbell123/dosbox-x.git
                    cd dosbox-x
                    ./autogen.sh
                    ./configure --host=aarch64-linux-android --enable-core-inline --enable-dynrec
                    make -j$(nproc)
                    cp src/dosbox-x libdosbox-x.so
                    echo "SUCCESS: Built libdosbox-x.so"
                fi
                """.trimIndent() + "\n",
                StandardCharsets.UTF_8
            )
            scriptDosbox.setExecutable(true)
        }

        // 3. Wine & Box64 userspace rootfs setup recipe
        val scriptWine = File(kitsDir, SCRIPT_WINE_ROOTFS_SETUP)
        if (!scriptWine.exists()) {
            scriptWine.writeText(
                """
                #!/bin/bash
                set -e
                echo "=========================================================="
                echo " SnapVM Studio • Wine & Box64 Userspace Rootfs Setup"
                echo "=========================================================="

                TARGET_DIR="${'$'}{1:-${context.filesDir.absolutePath}/wine_rootfs}"
                mkdir -p "${'$'}TARGET_DIR/bin" "${'$'}TARGET_DIR/lib/wine" "${'$'}TARGET_DIR/share/wine"
                mkdir -p "${'$'}TARGET_DIR/drive_c/windows/system32"
                mkdir -p "${'$'}TARGET_DIR/drive_c/Program Files"

                echo "Creating Wine launcher wrappers in ${'$'}TARGET_DIR..."
                cat << 'EOF' > "${'$'}TARGET_DIR/bin/wine"
                #!/bin/sh
                echo "Executing Windows app in Wine rootfs: ${'$'}@"
                exec box64 "${'$'}{WINE_BIN:-wine}" "${'$'}@"
                EOF
                chmod +x "${'$'}TARGET_DIR/bin/wine"

                cat << 'EOF' > "${'$'}TARGET_DIR/bin/wineserver"
                #!/bin/sh
                exec box64 wineserver "${'$'}@"
                EOF
                chmod +x "${'$'}TARGET_DIR/bin/wineserver"

                echo "SUCCESS: Wine rootfs layout configured at ${'$'}TARGET_DIR"
                """.trimIndent() + "\n",
                StandardCharsets.UTF_8
            )
            scriptWine.setExecutable(true)
        }

        // Ensure 86Box, PCem, and DOSBox-X starter files exist
        ensure86BoxFiles(context)
        ensurePcemFiles(context)
        ensureDosBoxXFiles(context)
        ensureWineRootfsFiles(context)
    }

    fun ensure86BoxFiles(context: Context): File {
        val baseDir = File(context.filesDir, "86box").apply { mkdirs() }
        val romsDir = File(baseDir, "roms").apply { mkdirs() }
        File(romsDir, "machines").mkdirs()
        File(romsDir, "video").mkdirs()
        File(romsDir, "sound").mkdirs()

        val cfgFile = File(baseDir, "86box.cfg")
        if (!cfgFile.exists()) {
            cfgFile.writeText(
                """
                # SnapVM Studio Starter Configuration for 86Box
                [General]
                vid_renderer = sdl_software
                vid_resize = 1

                [Machine]
                machine = p65up5_cp55t2d
                cpu_family = pentium2_klamath
                cpu_speed = 266666666
                cpu_use_dynarec = 1
                mem_size = 131072
                time_sync = local

                [Video]
                gfxcard = voodoo_banshee
                voodoo = 1

                [Input devices]
                mouse_type = ps2

                [Sound]
                sndcard = sb16
                fm_driver = nuked

                [Network]
                net_01_card = pcnetpci
                net_01_net_type = slirp
                """.trimIndent() + "\n",
                StandardCharsets.UTF_8
            )
        }
        return romsDir
    }

    fun ensurePcemFiles(context: Context): File {
        val baseDir = File(context.filesDir, "pcem").apply { mkdirs() }
        val romsDir = File(baseDir, "roms").apply { mkdirs() }
        File(romsDir, "machines").mkdirs()
        File(romsDir, "video").mkdirs()

        val cfgFile = File(baseDir, "pcem.cfg")
        if (!cfgFile.exists()) {
            cfgFile.writeText(
                """
                # SnapVM Studio Starter Configuration for PCem
                [Machine]
                machine = socket7_gigabyte_ga586hx
                cpu_family = pentium_mmx
                cpu = 200
                mem_size = 64

                [Video]
                gfxcard = voodoo2

                [Sound]
                sndcard = sb16

                [Network]
                net_card = pcnetpci
                """.trimIndent() + "\n",
                StandardCharsets.UTF_8
            )
        }
        return romsDir
    }

    fun ensureDosBoxXFiles(context: Context): File {
        val baseDir = File(context.filesDir, "dosbox_x").apply { mkdirs() }
        val confFile = File(baseDir, "dosbox-x.conf")
        if (!confFile.exists()) {
            confFile.writeText(
                """
                # SnapVM Studio Starter Configuration for DOSBox-X
                [sdl]
                output = surface
                autolock = true

                [dosbox]
                machine = svga_s3
                memsize = 64

                [cpu]
                core = dynamic
                cputype = pentium_mmx
                cycles = max

                [voodoo]
                voodoo_card = auto

                [sblaster]
                sbtype = sb16
                sbbase = 220
                irq = 7
                dma = 1
                hdma = 5

                [autoexec]
                @echo off
                echo SnapVM Studio DOSBox-X Environment Ready.
                """.trimIndent() + "\n",
                StandardCharsets.UTF_8
            )
        }
        return confFile
    }

    fun ensureWineRootfsFiles(context: Context): File {
        val rootfsDir = File(context.filesDir, "wine_rootfs").apply { mkdirs() }
        val binDir = File(rootfsDir, "bin").apply { mkdirs() }
        val libDir = File(rootfsDir, "lib/wine").apply { mkdirs() }
        val shareDir = File(rootfsDir, "share/wine").apply { mkdirs() }
        val driveC = File(rootfsDir, "drive_c/windows/system32").apply { mkdirs() }
        File(rootfsDir, "drive_c/Program Files").mkdirs()
        File(rootfsDir, "drive_c/users/SnapUser").mkdirs()

        val wineWrapper = File(binDir, "wine")
        if (!wineWrapper.exists()) {
            wineWrapper.writeText(
                """
                #!/bin/sh
                # SnapVM Studio Wine Wrapper
                export WINEPREFIX="${rootfsDir.absolutePath}"
                exec box64 wine "$@"
                """.trimIndent() + "\n",
                StandardCharsets.UTF_8
            )
            wineWrapper.setExecutable(true)
        }

        val wineServer = File(binDir, "wineserver")
        if (!wineServer.exists()) {
            wineServer.writeText(
                """
                #!/bin/sh
                export WINEPREFIX="${rootfsDir.absolutePath}"
                exec box64 wineserver "$@"
                """.trimIndent() + "\n",
                StandardCharsets.UTF_8
            )
            wineServer.setExecutable(true)
        }

        val regFile = File(rootfsDir, "system.reg")
        if (!regFile.exists()) {
            regFile.writeText(
                """
                WINE REGISTRY Version 2
                ;; SnapVM Studio Starter Wine Registry
                [Software\\Microsoft\\Windows\\CurrentVersion] 1700000000
                "ProgramFilesDir"="C:\\Program Files"
                "CommonFilesDir"="C:\\Program Files\\Common Files"
                """.trimIndent() + "\n",
                StandardCharsets.UTF_8
            )
        }

        return rootfsDir
    }

    fun is86BoxRomsInstalled(context: Context): Boolean {
        val romsDir = File(context.filesDir, "86box/roms")
        return romsDir.exists() && (romsDir.listFiles()?.isNotEmpty() == true)
    }

    fun isPcemRomsInstalled(context: Context): Boolean {
        val romsDir = File(context.filesDir, "pcem/roms")
        return romsDir.exists() && (romsDir.listFiles()?.isNotEmpty() == true)
    }

    fun isWineRootfsInstalled(context: Context): Boolean {
        val dir = File(context.filesDir, "wine_rootfs")
        return Box64WineRootfsHelper.isValidWineRootfs(dir)
    }

    /**
     * Packs all build scripts, starter configuration files, and documentation into a single ZIP
     * bundle that users can export or transfer to Termux.
     */
    fun exportEngineKitZip(context: Context): ByteArray {
        ensureAllBuildKits(context)
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            val kitsDir = File(context.filesDir, "build_kits")
            kitsDir.listFiles()?.forEach { file ->
                if (file.isFile) {
                    zos.putNextEntry(ZipEntry("build_kits/${file.name}"))
                    zos.write(file.readBytes())
                    zos.closeEntry()
                }
            }

            val eightySixBoxCfg = File(context.filesDir, "86box/86box.cfg")
            if (eightySixBoxCfg.exists()) {
                zos.putNextEntry(ZipEntry("86box/86box.cfg"))
                zos.write(eightySixBoxCfg.readBytes())
                zos.closeEntry()
            }

            val pcemCfg = File(context.filesDir, "pcem/pcem.cfg")
            if (pcemCfg.exists()) {
                zos.putNextEntry(ZipEntry("pcem/pcem.cfg"))
                zos.write(pcemCfg.readBytes())
                zos.closeEntry()
            }

            val dosboxConf = File(context.filesDir, "dosbox_x/dosbox-x.conf")
            if (dosboxConf.exists()) {
                zos.putNextEntry(ZipEntry("dosbox_x/dosbox-x.conf"))
                zos.write(dosboxConf.readBytes())
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }
}
