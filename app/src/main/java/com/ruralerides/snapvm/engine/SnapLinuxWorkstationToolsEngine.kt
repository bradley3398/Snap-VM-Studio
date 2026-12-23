package com.ruralerides.snapvm.engine

import android.system.Os
import java.io.File
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Sections 5, 6, 7 & 8:
 * - Single-App `.desktop` scanner with `--no-sandbox` compatibility toggle.
 * - Jailed Container File Explorer & Unix LF Code Editor helpers.
 * - Live `SnapPorts` TCP listener parser (`/proc/net/tcp` & `tcp6`).
 * - Git & Ed25519 SSH Key Studio.
 * - Dev & Creator Workspace Recipes.
 * - Named Snapshot Timeline, Forking & Ephemeral Sandbox Rollback.
 * - Native XFCE4 Trixie Panel Plugin Suite (availability-filtered).
 * - GPU Shader Cache Manager & Benchmark Scorecard store.
 */
object SnapLinuxWorkstationToolsEngine {

    // =========================================================================
    // 1. SINGLE-APP .DESKTOP SCANNER
    // =========================================================================

    private val CHROMIUM_ELECTRON_TOKENS = setOf(
        "chromium", "chromium-browser", "google-chrome", "google-chrome-stable",
        "brave", "brave-browser", "vivaldi", "code", "codium", "vscodium",
        "electron", "discord", "obsidian", "spotify", "slack", "element-desktop",
        "signal-desktop", "postman", "cursor"
    )

    private val FIREFOX_GECKO_TOKENS = setOf(
        "firefox", "firefox-esr", "firefox-nightly", "librewolf", "waterfox",
        "floorp", "thunderbird"
    )

    data class DesktopAppEntry(
        val id: String,
        val name: String,
        val execRaw: String,
        val iconName: String,
        val categories: List<String>,
        val isTerminal: Boolean,
        val desktopFileRelativePath: String,
        val workingDir: String = "/root"
    ) {
        fun executableBasename(): String {
            val trimmed = execRaw.trim()
            if (trimmed.isEmpty()) return ""
            val tokens = Regex("""'[^']*'|"[^"]*"|\S+""").findAll(trimmed).map {
                it.value.trim('"', '\'')
            }.toList()
            // Skip leading env / env assignments (e.g. `env FOO=1 /usr/bin/firefox %u`)
            var idx = 0
            while (idx < tokens.size) {
                val tok = tokens[idx]
                if (tok == "env" || tok == "/usr/bin/env" || (tok.contains('=') && !tok.startsWith("-"))) {
                    idx++
                } else {
                    break
                }
            }
            val bin = tokens.getOrNull(idx) ?: tokens.firstOrNull().orEmpty()
            return bin.substringAfterLast('/').lowercase(Locale.ROOT)
        }

        fun isChromiumOrElectron(): Boolean {
            val base = executableBasename()
            return base in CHROMIUM_ELECTRON_TOKENS ||
                base.startsWith("chromium") ||
                base.contains("electron")
        }

        fun isFirefoxOrGecko(): Boolean {
            val base = executableBasename()
            return base in FIREFOX_GECKO_TOKENS || base.startsWith("firefox")
        }

        fun buildLaunchCommand(
            noSandbox: Boolean = false,
            extraEnv: Map<String, String> = emptyMap(),
            displayEnv: String = "127.0.0.1:10",
            autoCompatFlags: Boolean = true
        ): String {
            fun shSingleQuote(raw: String): String = "'" + raw.replace("'", "'\"'\"'") + "'"
            val validEnvKeyRegex = Regex("^[A-Za-z_][A-Za-z0-9_]*$")
            // Strip freedesktop field codes (%u, %U, %f, %F, %i, %c, %k, %d, %D, %n, %N, %v, %m),
            // including single- or double-quoted forms like `"%U"` or `'%F'`, and unescape `%%` -> `%`.
            var cleaned = execRaw
                .replace(Regex("""(?<=^|\s)["']?%[fFuUdDnNickvm]["']?(?=\s|$)"""), "")
                .replace("%%", "%")
                .replace(Regex("""\s{2,}"""), " ")
                .trim()

            val needsNoSandbox = noSandbox || (autoCompatFlags && isChromiumOrElectron())
            if (autoCompatFlags) {
                cleaned = when {
                    cleaned == "/usr/bin/firefox" || cleaned.startsWith("/usr/bin/firefox ") ->
                        "/usr/local/bin/firefox" + cleaned.removePrefix("/usr/bin/firefox")
                    cleaned == "/usr/bin/chromium" || cleaned.startsWith("/usr/bin/chromium ") ->
                        "/usr/local/bin/chromium" + cleaned.removePrefix("/usr/bin/chromium")
                    cleaned == "/usr/bin/chromium-browser" || cleaned.startsWith("/usr/bin/chromium-browser ") ->
                        "/usr/local/bin/chromium" + cleaned.removePrefix("/usr/bin/chromium-browser")
                    else -> cleaned
                }
            }
            if (needsNoSandbox && !cleaned.contains("--no-sandbox")) {
                cleaned = "$cleaned --no-sandbox"
            }
            if (autoCompatFlags && isChromiumOrElectron() && !cleaned.contains("--disable-dev-shm-usage")) {
                cleaned = "$cleaned --disable-dev-shm-usage"
            }

            val mergedEnv = linkedMapOf<String, String>()
            if (autoCompatFlags) {
                mergedEnv["XDG_RUNTIME_DIR"] = "/tmp/runtime-root"
                mergedEnv["GDK_BACKEND"] = "x11"
                mergedEnv["GDK_CORE_DEVICE_EVENTS"] = "1"
                mergedEnv["QT_QPA_PLATFORM"] = "xcb"
                mergedEnv["QT_X11_NO_MITSHM"] = "1"
                mergedEnv["QT_XCB_NO_XI2"] = "1"
                mergedEnv["QT_XKB_CONFIG_ROOT"] = "/usr/share/X11/xkb"
                mergedEnv["XKB_CONFIG_ROOT"] = "/usr/share/X11/xkb"
                mergedEnv["NO_AT_BRIDGE"] = "1"
                mergedEnv["DBUS_FATAL_WARNINGS"] = "0"
                mergedEnv["GSETTINGS_BACKEND"] = "keyfile"
                mergedEnv["GDK_DISABLE_SHM"] = "1"
                mergedEnv["LANG"] = "C.UTF-8"
                mergedEnv["LC_ALL"] = "C.UTF-8"
                mergedEnv["TMPDIR"] = "/tmp"
                mergedEnv["SDL_VIDEODRIVER"] = "x11"
                if (isFirefoxOrGecko()) {
                    mergedEnv["MOZ_FAKE_NO_SANDBOX"] = "1"
                    mergedEnv["MOZ_DISABLE_CONTENT_SANDBOX"] = "1"
                    mergedEnv["MOZ_ENABLE_WAYLAND"] = "0"
                }
            }
            extraEnv.forEach { (k, v) ->
                val trimmedKey = k.trim()
                if (validEnvKeyRegex.matches(trimmedKey)) {
                    mergedEnv[trimmedKey] = v
                }
            }

            val envPrefix = buildString {
                append("export DISPLAY=${shSingleQuote(displayEnv)}; ")
                mergedEnv.forEach { (k, v) ->
                    append("export $k=${shSingleQuote(v)}; ")
                }
            }
            return "$envPrefix cd ${shSingleQuote(workingDir)} 2>/dev/null || true; exec $cleaned"
        }
    }

    /**
     * Scans `usr/share/applications` and user `.local/share/applications` using symlink-safe NIO
     * traversal (NO `FOLLOW_LINKS`).
     */
    fun scanDesktopApps(rootfsDir: File): List<DesktopAppEntry> {
        val searchRels = listOf("usr/share/applications", "root/.local/share/applications")
        val apps = linkedMapOf<String, DesktopAppEntry>()
        val homeDir = File(rootfsDir, "home")
        val allRels = buildList {
            addAll(searchRels)
            homeDir.listFiles()?.filter { it.isDirectory }?.forEach { u ->
                add("home/${u.name}/.local/share/applications")
            }
        }
        allRels.forEach { rel ->
            val dir = File(rootfsDir, rel)
            if (!dir.isDirectory || runCatching { Files.isSymbolicLink(dir.toPath()) }.getOrDefault(false)) return@forEach
            val rootPath = rootfsDir.toPath().toAbsolutePath().normalize()
            runCatching {
                Files.walkFileTree(
                    dir.toPath(),
                    emptySet(),
                    2,
                    object : SimpleFileVisitor<Path>() {
                        override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                            if (attrs.isRegularFile && !attrs.isSymbolicLink && file.toString().endsWith(".desktop")) {
                                val text = runCatching { String(Files.readAllBytes(file), Charsets.UTF_8) }.getOrNull()
                                if (text != null) {
                                    val relPath = rootPath.relativize(file.toAbsolutePath().normalize()).toString()
                                    parseDesktopEntry(text, relPath)?.let { entry ->
                                        apps[entry.id] = entry
                                    }
                                }
                            }
                            return FileVisitResult.CONTINUE
                        }

                        override fun visitFileFailed(file: Path, exc: java.io.IOException): FileVisitResult =
                            FileVisitResult.CONTINUE
                    }
                )
            }
        }
        return apps.values.sortedBy { it.name.lowercase(Locale.ROOT) }
    }

    private fun sanitizeIconName(raw: String): String {
        val cleaned = raw.trim().filter { it >= ' ' && it != '\u007F' }
        if (cleaned.isEmpty()) return ""
        // Reject path traversal segments in malformed Icon= paths
        if (cleaned.replace('\\', '/').split('/').any { it == ".." }) return ""
        return cleaned.take(256)
    }

    fun parseDesktopEntry(content: String, relativePath: String): DesktopAppEntry? {
        var inMain = false
        var name = ""
        var localizedNameFallback = ""
        var exec = ""
        var icon = ""
        var cats = ""
        var type = ""
        var terminal = false
        var noDisplay = false
        var hidden = false
        var path = "/root"
        content.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEach
            if (line.startsWith("[")) {
                inMain = line == "[Desktop Entry]"
                return@forEach
            }
            if (!inMain || !line.contains('=')) return@forEach
            val k = line.substringBefore('=').trim()
            val v = line.substringAfter('=').trim()
            when {
                k == "Type" -> if (type.isEmpty()) type = v
                k == "Name" -> if (name.isEmpty()) name = v
                k.startsWith("Name[") && k.endsWith("]") -> if (localizedNameFallback.isEmpty()) localizedNameFallback = v
                k == "Exec" -> if (exec.isEmpty()) exec = v
                k == "Icon" -> if (icon.isEmpty()) icon = sanitizeIconName(v)
                k == "Categories" -> if (cats.isEmpty()) cats = v
                k == "Terminal" -> terminal = v.equals("true", ignoreCase = true)
                k == "NoDisplay" -> noDisplay = v.equals("true", ignoreCase = true)
                k == "Hidden" -> hidden = v.equals("true", ignoreCase = true)
                k == "Path" -> if (v.isNotBlank() && !v.contains('\u0000')) path = v
            }
        }
        if (type.isNotBlank() && !type.equals("Application", ignoreCase = true)) return null
        val resolvedName = name.ifBlank { localizedNameFallback }
        if (noDisplay || hidden || resolvedName.isBlank() || exec.isBlank()) return null
        val slug = relativePath.substringAfterLast('/').removeSuffix(".desktop").ifBlank { "app" }
        return DesktopAppEntry(
            id = slug,
            name = resolvedName,
            execRaw = exec,
            iconName = icon,
            categories = cats.split(';').map { it.trim() }.filter { it.isNotEmpty() },
            isTerminal = terminal,
            desktopFileRelativePath = relativePath,
            workingDir = path
        )
    }

    /**
     * Builds a nested Wayland (`weston` over X11 backend) launch command inside PRoot
     * so Wayland-first apps run without requiring kernel DRM/KMS.
     */
    fun buildNestedWaylandWestonCommand(
        displayEnv: String = "127.0.0.1:10",
        width: Int = 1280,
        height: Int = 720,
        appCommand: String = ""
    ): String {
        val w = width.coerceIn(640, 3840)
        val h = height.coerceIn(480, 2160)
        val prep = "export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:\${PATH:-}; " +
            "export DISPLAY=$displayEnv XDG_RUNTIME_DIR=/tmp/runtime-root XKB_CONFIG_ROOT=/usr/share/X11/xkb QT_XKB_CONFIG_ROOT=/usr/share/X11/xkb LIBGL_ALWAYS_SOFTWARE=1; " +
            "mkdir -p \"\$XDG_RUNTIME_DIR\"; chmod 700 \"\$XDG_RUNTIME_DIR\"; " +
            "if ! command -v weston >/dev/null 2>&1 && ! command -v wayfire >/dev/null 2>&1; then " +
            "echo '[SnapLinux] weston missing — auto-provisioning nested Wayland compositor...'; " +
            "if command -v apt-get >/dev/null 2>&1; then " +
            "DEBIAN_FRONTEND=noninteractive dpkg --configure -a --force-confdef --force-confold >/dev/null 2>&1 || true; " +
            "apt-get update -qq && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends weston xwayland || true; " +
            "elif command -v apk >/dev/null 2>&1; then apk add --no-cache weston xwayland || true; " +
            "elif command -v pacman >/dev/null 2>&1; then pacman -Sy --noconfirm weston xorg-xwayland || true; " +
            "elif command -v dnf >/dev/null 2>&1; then dnf install -y weston || true; fi; fi; "
        val cleanApp = appCommand.trim()
        return if (cleanApp.isBlank()) {
            prep +
                "if command -v weston >/dev/null 2>&1; then weston --backend=x11-backend.so --width=$w --height=$h; " +
                "elif command -v wayfire >/dev/null 2>&1; then exec wayfire; " +
                "else echo '[SnapLinux] weston/wayfire unavailable. Install with: apt-get install -y weston'; exit 127; fi"
        } else {
            prep +
                "if command -v weston >/dev/null 2>&1; then weston --backend=x11-backend.so --width=$w --height=$h --shell=kiosk-shell.so & sleep 2; WAYLAND_DISPLAY=wayland-1 $cleanApp; " +
                "elif command -v wayfire >/dev/null 2>&1; then wayfire & sleep 2; WAYLAND_DISPLAY=wayland-1 $cleanApp; " +
                "else echo '[SnapLinux] weston/wayfire unavailable. Install with: apt-get install -y weston'; exit 127; fi"
        }
    }

    // =========================================================================
    // 2. JAILED CONTAINER FILE EXPLORER & CODE EDITOR
    // =========================================================================

    data class RootfsFileNode(
        val name: String,
        val relativePath: String,
        val isDirectory: Boolean,
        val isSymlink: Boolean,
        val symlinkTarget: String?,
        val sizeBytes: Long,
        val isExecutable: Boolean
    )

    fun listRootfsDirectory(rootfsDir: File, relativeDir: String): List<RootfsFileNode> {
        val normRoot = rootfsDir.toPath().toAbsolutePath().normalize()
        val safeRel = relativeDir.trimStart('/').replace("..", "")
        val target = if (safeRel.isBlank()) normRoot.toFile() else RootfsSafeIo.resolveInsideRootfs(rootfsDir, safeRel)
        if (!target.toPath().toAbsolutePath().normalize().startsWith(normRoot)) return emptyList()
        if (!target.isDirectory) return emptyList()

        return target.listFiles().orEmpty().mapNotNull { child ->
            val p = child.toPath()
            val isSym = runCatching { Files.isSymbolicLink(p) }.getOrDefault(false)
            val symTarget = if (isSym) runCatching { Files.readSymbolicLink(p).toString() }.getOrNull() else null
            val isDir = if (isSym) false else child.isDirectory
            val size = if (isDir || isSym) 0L else child.length()
            val exec = if (isDir || isSym) false else child.canExecute()
            val rel = normRoot.relativize(p.toAbsolutePath().normalize()).toString().replace('\\', '/')
            RootfsFileNode(
                name = child.name,
                relativePath = rel,
                isDirectory = isDir,
                isSymlink = isSym,
                symlinkTarget = symTarget,
                sizeBytes = size,
                isExecutable = exec
            )
        }.sortedWith(compareByDescending<RootfsFileNode> { it.isDirectory }.thenBy { it.name.lowercase(Locale.ROOT) })
    }

    fun writeTextFileUnixLfSafe(rootfsDir: File, relativePath: String, content: String, executable: Boolean = false): File =
        RootfsSafeIo.safeWriteRootfsText(rootfsDir, relativePath, content, executable = executable)

    fun computeFileSha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { inp ->
            val buf = ByteArray(16384)
            while (true) {
                val n = inp.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun chmodExecutable(rootfsDir: File, relativePath: String): Boolean {
        val target = RootfsSafeIo.resolveInsideRootfs(rootfsDir, relativePath)
        if (!target.isFile || runCatching { Files.isSymbolicLink(target.toPath()) }.getOrDefault(false)) return false
        return runCatching {
            Os.chmod(target.absolutePath, 0x1ED /* 0755 */)
            true
        }.getOrElse {
            target.setExecutable(true, false)
        }
    }

    // =========================================================================
    // 3. LIVE `SnapPorts` TCP LISTENER PARSER
    // =========================================================================

    data class ListeningPort(
        val port: Int,
        val protocol: String,
        val localAddress: String,
        val label: String
    )

    private val WELL_KNOWN_PORT_LABELS = mapOf(
        22 to "SSH",
        2222 to "SnapSSH",
        3000 to "Node / React",
        5173 to "Vite Dev Server",
        5900 to "QEMU VNC",
        5901 to "Linux x11vnc",
        8000 to "Python / FastAPI",
        8080 to "HTTP / code-server",
        8384 to "Syncthing UI",
        8888 to "JupyterLab",
        11434 to "Local API"
    )

    /**
     * Parses real Linux `/proc/net/tcp` and `/proc/net/tcp6` content for `0A` (`TCP_LISTEN`) sockets.
     */
    fun parseProcNetTcpListeners(procNetTcpContent: String, protocol: String = "TCP"): List<ListeningPort> {
        val out = linkedMapOf<Int, ListeningPort>()
        procNetTcpContent.lineSequence().drop(1).forEach { raw ->
            val cols = raw.trim().split(Regex("\\s+"))
            if (cols.size < 4) return@forEach
            val state = cols[3].uppercase(Locale.ROOT)
            if (state != "0A") return@forEach // 0A == TCP_LISTEN
            val localHex = cols[1]
            val portHex = localHex.substringAfter(':', "")
            val port = portHex.toIntOrNull(16) ?: return@forEach
            if (port !in 1..65535) return@forEach
            val addr = if (localHex.startsWith("0100007F")) "127.0.0.1" else "0.0.0.0"
            out[port] = ListeningPort(
                port = port,
                protocol = protocol,
                localAddress = addr,
                label = WELL_KNOWN_PORT_LABELS[port] ?: "Service :$port"
            )
        }
        return out.values.sortedBy { it.port }
    }

    fun formatLanUrl(lanIp: String, port: Int): String = "http://$lanIp:$port"

    // =========================================================================
    // 4. GIT & ED25519 SSH KEY STUDIO
    // =========================================================================

    fun configureGitUser(
        rootfsDir: File,
        userName: String,
        userEmail: String,
        linuxUser: String = "root"
    ): File {
        val rel = if (linuxUser == "root" || linuxUser.isBlank()) {
            "root/.gitconfig"
        } else {
            "home/${SnapLinuxProcessAndSecurityEngine.sanitizeLinuxUsername(linuxUser)}/.gitconfig"
        }
        val body = buildString {
            appendLine("[user]")
            appendLine("    name = ${userName.trim()}")
            appendLine("    email = ${userEmail.trim()}")
            appendLine("[init]")
            appendLine("    defaultBranch = main")
            appendLine("[core]")
            appendLine("    autocrlf = input")
        }
        return RootfsSafeIo.safeWriteRootfsText(rootfsDir, rel, body)
    }

    fun sshDirRelative(linuxUser: String = "root"): String =
        if (linuxUser == "root" || linuxUser.isBlank()) "root/.ssh"
        else "home/${SnapLinuxProcessAndSecurityEngine.sanitizeLinuxUsername(linuxUser)}/.ssh"

    fun buildEd25519KeygenScript(linuxUser: String = "root", comment: String = "snapvm@android"): String {
        val sshRel = "/${sshDirRelative(linuxUser)}"
        val safeComment = comment.replace("'", "'\"'\"'")
        return buildString {
            appendLine("mkdir -p \"$sshRel\" && chmod 700 \"$sshRel\"")
            appendLine("if [ ! -f \"$sshRel/id_ed25519\" ]; then")
            appendLine("  ssh-keygen -t ed25519 -C '$safeComment' -f \"$sshRel/id_ed25519\" -N \"\"")
            appendLine("fi")
            appendLine("chmod 600 \"$sshRel/id_ed25519\"")
            appendLine("chmod 644 \"$sshRel/id_ed25519.pub\"")
            appendLine("cat \"$sshRel/id_ed25519.pub\"")
        }
    }

    fun readSshPublicKey(rootfsDir: File, linuxUser: String = "root"): String? {
        val f = RootfsSafeIo.resolveInsideRootfs(rootfsDir, "${sshDirRelative(linuxUser)}/id_ed25519.pub")
        return if (f.isFile) runCatching { f.readText(Charsets.UTF_8).trim() }.getOrNull() else null
    }

    // =========================================================================
    // 5. DEV & CREATOR RECIPES
    // =========================================================================

    data class DevStackRecipe(
        val id: String,
        val title: String,
        val subtitle: String,
        val aptPackages: List<String>,
        val apkPackages: List<String>
    )

    val DEV_RECIPES: List<DevStackRecipe> = listOf(
        DevStackRecipe(
            id = "fullstack_web",
            title = "Full-Stack Web Stack",
            subtitle = "Node.js + npm + TypeScript / Vite ready",
            aptPackages = listOf("nodejs", "npm", "git", "curl", "ca-certificates"),
            apkPackages = listOf("nodejs", "npm", "git", "curl")
        ),
        DevStackRecipe(
            id = "python_data",
            title = "Python & Data Science",
            subtitle = "Python 3 + pip + venv + NumPy/Pandas",
            aptPackages = listOf("python3", "python3-pip", "python3-venv", "python3-numpy", "python3-pandas"),
            apkPackages = listOf("python3", "py3-pip", "py3-numpy", "py3-pandas")
        ),
        DevStackRecipe(
            id = "native_cpp_rust",
            title = "Native C/C++ & Rust",
            subtitle = "GCC/Clang + CMake + Ninja + GDB + Cargo",
            aptPackages = listOf("build-essential", "clang", "cmake", "ninja-build", "gdb", "rustc", "cargo"),
            apkPackages = listOf("build-base", "clang", "cmake", "ninja", "gdb", "rust", "cargo")
        ),
        DevStackRecipe(
            id = "jvm_cli",
            title = "Android / JVM CLI Stack",
            subtitle = "OpenJDK + Gradle + unzip + git",
            aptPackages = listOf("default-jdk-headless", "gradle", "git", "unzip", "curl"),
            apkPackages = listOf("openjdk17-jdk", "gradle", "git", "unzip", "curl")
        )
    )

    // =========================================================================
    // 6. NAMED SNAPSHOT TIMELINE, FORKING & EPHEMERAL SANDBOX
    // =========================================================================

    data class SnapshotRecord(
        val id: String,
        val label: String,
        val createdAtMs: Long,
        val sizeBytes: Long,
        val notes: String,
        val snapshotDir: File
    )

    fun snapshotsRoot(containerDir: File): File =
        File(containerDir, "snapshots").apply { mkdirs() }

    fun createNamedSnapshot(
        containerDir: File,
        label: String,
        notes: String = ""
    ): SnapshotRecord {
        val rootfs = File(containerDir, "rootfs")
        val ts = System.currentTimeMillis()
        val slug = label.trim().lowercase(Locale.ROOT).replace(Regex("[^a-z0-9_-]"), "_").ifBlank { "snap" }.take(24)
        val snapId = "${slug}_$ts"
        val snapDir = File(snapshotsRoot(containerDir), snapId)
        val snapRootfs = File(snapDir, "rootfs")
        RootfsSafeIo.copyDirectoryPreservingSymlinksNoFollow(rootfs, snapRootfs)
        val (sizeBytes, _) = RootfsSafeIo.measureDirectoryNoFollow(snapRootfs, maxDepth = 16)
        RootfsSafeIo.safeWriteFileAtomic(
            File(snapDir, "meta.txt"),
            "id=$snapId\nlabel=${label.ifBlank { snapId }}\ncreatedAtMs=$ts\nsizeBytes=$sizeBytes\nnotes=$notes\n"
        )
        return SnapshotRecord(snapId, label.ifBlank { snapId }, ts, sizeBytes, notes, snapDir)
    }

    fun listNamedSnapshots(containerDir: File): List<SnapshotRecord> {
        val root = snapshotsRoot(containerDir)
        return root.listFiles().orEmpty()
            .filter { it.isDirectory && File(it, "rootfs").isDirectory }
            .map { dir ->
                val meta = File(dir, "meta.txt")
                val props = if (meta.isFile) {
                    meta.readLines().mapNotNull { ln ->
                        val eq = ln.indexOf('=')
                        if (eq > 0) ln.substring(0, eq) to ln.substring(eq + 1) else null
                    }.toMap()
                } else emptyMap()
                SnapshotRecord(
                    id = props["id"] ?: dir.name,
                    label = props["label"] ?: dir.name,
                    createdAtMs = props["createdAtMs"]?.toLongOrNull() ?: dir.lastModified(),
                    sizeBytes = props["sizeBytes"]?.toLongOrNull() ?: 0L,
                    notes = props["notes"].orEmpty(),
                    snapshotDir = dir
                )
            }
            .sortedByDescending { it.createdAtMs }
    }

    fun rollbackSnapshot(containerDir: File, snapshot: SnapshotRecord): Boolean {
        val snapRootfs = File(snapshot.snapshotDir, "rootfs")
        if (!snapRootfs.isDirectory) return false
        val activeRootfs = File(containerDir, "rootfs")
        RootfsSafeIo.deleteDirectoryNoFollow(activeRootfs)
        RootfsSafeIo.copyDirectoryPreservingSymlinksNoFollow(snapRootfs, activeRootfs)
        return true
    }

    fun forkSnapshotToNewContainer(
        filesDir: File,
        snapshot: SnapshotRecord,
        newContainerId: String,
        newName: String,
        baseConfig: SnapLinuxContainerConfigStore.SnapLinuxContainerConfig
    ): File {
        val snapRootfs = File(snapshot.snapshotDir, "rootfs")
        val targetDir = File(filesDir, "snaplinux_containers/$newContainerId").apply { mkdirs() }
        val targetRootfs = File(targetDir, "rootfs")
        RootfsSafeIo.copyDirectoryPreservingSymlinksNoFollow(snapRootfs, targetRootfs)
        SnapLinuxContainerConfigStore.saveConfig(
            targetDir,
            baseConfig.copy(containerId = newContainerId, name = newName, createdAtMs = System.currentTimeMillis())
        )
        return targetDir
    }

    // =========================================================================
    // 7. NATIVE XFCE4 TRIXIE PANEL PLUGIN SUITE
    // =========================================================================

    val XFCE4_TRIXIE_PLUGINS: List<String> = listOf(
        "xfce4-docklike-plugin",
        "xfce4-whiskermenu-plugin",
        "xfce4-genmon-plugin",
        "xfce4-cpugraph-plugin",
        "xfce4-netload-plugin",
        "xfce4-fsguard-plugin",
        "xfce4-pulseaudio-plugin",
        "xfce4-places-plugin",
        "xfce4-datetime-plugin",
        "xfce4-screensaver"
    )

    fun buildAvailabilityFilteredPluginInstallScript(): String = buildString {
        appendLine("#!/bin/sh")
        appendLine("set +e")
        appendLine("INSTALL_LIST=\"\"")
        XFCE4_TRIXIE_PLUGINS.forEach { pkg ->
            appendLine("if apt-cache show '$pkg' >/dev/null 2>&1; then INSTALL_LIST=\"\$INSTALL_LIST $pkg\"; fi")
        }
        appendLine("if [ -n \"\$INSTALL_LIST\" ]; then DEBIAN_FRONTEND=noninteractive apt-get install -y \$INSTALL_LIST; fi")
    }

    fun buildDynamicXfcePanelXml(installedPlugins: Set<String>): String {
        val menuPlugin = if ("xfce4-whiskermenu-plugin" in installedPlugins) "whiskermenu" else "applicationsmenu"
        val barPlugin = if ("xfce4-docklike-plugin" in installedPlugins) "docklike" else "tasklist"
        return buildString {
            appendLine("<?xml version=\"1.0\" encoding=\"UTF-8\"?>")
            appendLine("<channel name=\"xfce4-panel\" version=\"1.0\">")
            appendLine("  <property name=\"plugins\" type=\"empty\">")
            appendLine("    <property name=\"plugin-1\" type=\"string\" value=\"$menuPlugin\"/>")
            appendLine("    <property name=\"plugin-2\" type=\"string\" value=\"$barPlugin\"/>")
            if ("xfce4-genmon-plugin" in installedPlugins) {
                appendLine("    <property name=\"plugin-3\" type=\"string\" value=\"genmon\"/>")
            }
            if ("xfce4-cpugraph-plugin" in installedPlugins) {
                appendLine("    <property name=\"plugin-4\" type=\"string\" value=\"cpugraph\"/>")
            }
            if ("xfce4-pulseaudio-plugin" in installedPlugins) {
                appendLine("    <property name=\"plugin-5\" type=\"string\" value=\"pulseaudio\"/>")
            }
            appendLine("    <property name=\"plugin-6\" type=\"string\" value=\"clock\"/>")
            appendLine("  </property>")
            appendLine("</channel>")
        }
    }

    // =========================================================================
    // 8. GPU SHADER CACHE MANAGER & BENCHMARK SCORECARD
    // =========================================================================

    data class BenchmarkScoreEntry(
        val driverLabel: String,
        val benchmarkName: String,
        val scoreFps: Float,
        val timestampMs: Long
    )

    fun measureShaderCacheBytes(rootfsDir: File): Long {
        val candidates = listOf(
            "root/.cache/mesa_shader_cache",
            "root/.cache/mesa_shader_cache_db",
            "root/.cache/radv_builtin_shaders64",
            "tmp/dxvk_cache"
        )
        return candidates.sumOf { rel ->
            RootfsSafeIo.measureDirectoryNoFollow(File(rootfsDir, rel), maxDepth = 8).first
        }
    }

    fun clearShaderCaches(rootfsDir: File): Int {
        val candidates = listOf(
            "root/.cache/mesa_shader_cache",
            "root/.cache/mesa_shader_cache_db",
            "root/.cache/radv_builtin_shaders64",
            "tmp/dxvk_cache"
        )
        var cleared = 0
        candidates.forEach { rel ->
            val d = File(rootfsDir, rel)
            if (d.exists() && RootfsSafeIo.deleteDirectoryNoFollow(d)) {
                cleared++
            }
        }
        return cleared
    }

    fun saveBenchmarkScore(containerDir: File, entry: BenchmarkScoreEntry) {
        val file = File(containerDir, "benchmarks.tsv")
        val existing = if (file.isFile) runCatching { file.readText(Charsets.UTF_8) }.getOrDefault("") else ""
        val next = existing + "${entry.timestampMs}\t${entry.driverLabel}\t${entry.benchmarkName}\t${entry.scoreFps}\n"
        RootfsSafeIo.safeWriteFileAtomic(file, next)
    }

    fun loadBenchmarkScorecards(containerDir: File): List<BenchmarkScoreEntry> {
        val file = File(containerDir, "benchmarks.tsv")
        if (!file.isFile) return emptyList()
        return file.readLines().mapNotNull { line ->
            val p = line.split('\t')
            if (p.size < 4) return@mapNotNull null
            BenchmarkScoreEntry(
                timestampMs = p[0].toLongOrNull() ?: 0L,
                driverLabel = p[1],
                benchmarkName = p[2],
                scoreFps = p[3].toFloatOrNull() ?: 0f
            )
        }.sortedByDescending { it.timestampMs }
    }
}
