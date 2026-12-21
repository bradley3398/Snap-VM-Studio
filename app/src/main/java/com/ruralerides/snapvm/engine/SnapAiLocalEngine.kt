package com.ruralerides.snapvm.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * Section 7: SnapAI Local OpenAI-Compatible Runtime (`127.0.0.1:11434` Ollama / `llama.cpp`),
 * RAM & `StatFs`-aware GGUF Model Catalog, Local MCP Tool Bridge scoped strictly to `~/SnapShared`,
 * Real Crash Log Analyzer, and LAN Remote AI Server Offload Toggle.
 *
 * Strictly zero hardcoded API keys and all network/file I/O on `Dispatchers.IO`.
 */
object SnapAiLocalEngine {

    const val DEFAULT_LOCAL_ENDPOINT = "http://127.0.0.1:11434"

    data class GgufModelSpec(
        val id: String,
        val displayName: String,
        val paramsLabel: String,
        val quantLabel: String,
        val sizeGb: Double,
        val minRamGb: Int,
        val roleTag: String,
        val downloadUrl: String
    )

    data class LocalAiServerStatus(
        val endpointUrl: String,
        val isOnline: Boolean,
        val isLanOffload: Boolean,
        val availableModels: List<String>,
        val detail: String
    )

    data class McpWorkspaceToolResult(
        val toolName: String,
        val allowedPath: String,
        val output: String,
        val success: Boolean
    )

    data class CrashAnalysisReport(
        val severity: String,
        val rootCauseTitle: String,
        val matchedSignature: String,
        val recommendedAction: String
    )

    val GGUF_MODEL_CATALOG: List<GgufModelSpec> = listOf(
        GgufModelSpec(
            id = "qwen2.5-coder-1.5b",
            displayName = "Qwen2.5-Coder 1.5B Instruct",
            paramsLabel = "1.5B",
            quantLabel = "Q4_K_M",
            sizeGb = 1.0,
            minRamGb = 4,
            roleTag = "Coding / Shell",
            downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-Coder-1.5B-Instruct-GGUF/resolve/main/qwen2.5-coder-1.5b-instruct-q4_k_m.gguf"
        ),
        GgufModelSpec(
            id = "llama-3.2-3b",
            displayName = "Llama 3.2 3B Instruct",
            paramsLabel = "3B",
            quantLabel = "Q4_K_M",
            sizeGb = 2.0,
            minRamGb = 6,
            roleTag = "General Assistant",
            downloadUrl = "https://huggingface.co/bartowski/Llama-3.2-3B-Instruct-GGUF/resolve/main/Llama-3.2-3B-Instruct-Q4_K_M.gguf"
        ),
        GgufModelSpec(
            id = "phi-4-mini",
            displayName = "Phi-4 Mini Instruct",
            paramsLabel = "3.8B",
            quantLabel = "Q4_K_M",
            sizeGb = 2.5,
            minRamGb = 8,
            roleTag = "Reasoning / Logs",
            downloadUrl = "https://huggingface.co/bartowski/microsoft_Phi-4-mini-instruct-GGUF/resolve/main/microsoft_Phi-4-mini-instruct-Q4_K_M.gguf"
        ),
        GgufModelSpec(
            id = "gemma-3-4b",
            displayName = "Gemma 3 4B Instruct",
            paramsLabel = "4B",
            quantLabel = "Q4_K_M",
            sizeGb = 2.7,
            minRamGb = 8,
            roleTag = "Multipurpose",
            downloadUrl = "https://huggingface.co/bartowski/google_gemma-3-4b-it-GGUF/resolve/main/google_gemma-3-4b-it-Q4_K_M.gguf"
        ),
        GgufModelSpec(
            id = "deepseek-r1-distill-7b",
            displayName = "DeepSeek-R1 Distill Qwen 7B",
            paramsLabel = "7B",
            quantLabel = "Q4_K_M",
            sizeGb = 4.7,
            minRamGb = 12,
            roleTag = "Deep Analysis",
            downloadUrl = "https://huggingface.co/bartowski/DeepSeek-R1-Distill-Qwen-7B-GGUF/resolve/main/DeepSeek-R1-Distill-Qwen-7B-Q4_K_M.gguf"
        )
    )

    fun compatibleModelsForDevice(
        ramTier: UniversalDeviceProfiler.RamTier,
        availableStorageBytes: Long
    ): List<GgufModelSpec> {
        val availGb = availableStorageBytes.toDouble() / (1024.0 * 1024.0 * 1024.0)
        return GGUF_MODEL_CATALOG.filter { spec ->
            spec.minRamGb <= ramTier.maxRecommendedLocalAiGb * 2 &&
                spec.sizeGb <= ramTier.maxRecommendedLocalAiGb.toDouble() &&
                availGb >= (spec.sizeGb * 1.5)
        }
    }

    /**
     * Probes an OpenAI-compatible local (`127.0.0.1:11434`) or LAN Ollama/`llama.cpp` server.
     */
    suspend fun probeServerStatus(
        endpointUrl: String = DEFAULT_LOCAL_ENDPOINT
    ): LocalAiServerStatus = withContext(Dispatchers.IO) {
        val cleanEndpoint = endpointUrl.trim().trimEnd('/').ifBlank { DEFAULT_LOCAL_ENDPOINT }
        val isLan = !cleanEndpoint.contains("127.0.0.1") && !cleanEndpoint.contains("localhost")
        runCatching {
            val conn = (URL("$cleanEndpoint/v1/models").openConnection() as HttpURLConnection).apply {
                connectTimeout = 2_000
                readTimeout = 2_500
                requestMethod = "GET"
            }
            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    return@runCatching LocalAiServerStatus(
                        cleanEndpoint, false, isLan, emptyList(), "HTTP $code from $cleanEndpoint"
                    )
                }
                val body = conn.inputStream.bufferedReader().readText()
                val json = JSONObject(body)
                val arr = json.optJSONArray("data") ?: JSONArray()
                val models = buildList {
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.optString("id")?.takeIf { it.isNotBlank() }?.let { add(it) }
                    }
                }
                LocalAiServerStatus(
                    endpointUrl = cleanEndpoint,
                    isOnline = true,
                    isLanOffload = isLan,
                    availableModels = models,
                    detail = "Online (${models.size} models)"
                )
            } finally {
                conn.disconnect()
            }
        }.getOrElse { err ->
            LocalAiServerStatus(
                endpointUrl = cleanEndpoint,
                isOnline = false,
                isLanOffload = isLan,
                availableModels = emptyList(),
                detail = err.message ?: "Server unreachable"
            )
        }
    }

    /**
     * Sends a real OpenAI-compatible `/v1/chat/completions` request to local or LAN Ollama/`llama.cpp`.
     */
    suspend fun queryLocalCompletion(
        prompt: String,
        model: String = "qwen2.5-coder:1.5b",
        endpointUrl: String = DEFAULT_LOCAL_ENDPOINT
    ): Result<String> = withContext(Dispatchers.IO) {
        val cleanEndpoint = endpointUrl.trim().trimEnd('/').ifBlank { DEFAULT_LOCAL_ENDPOINT }
        runCatching {
            val payload = JSONObject().apply {
                put("model", model)
                put("stream", false)
                put(
                    "messages",
                    JSONArray().apply {
                        put(JSONObject().put("role", "system").put("content", "You are SnapAI inside SnapVM Studio. Be concise and technical."))
                        put(JSONObject().put("role", "user").put("content", prompt))
                    }
                )
            }
            val conn = (URL("$cleanEndpoint/v1/chat/completions").openConnection() as HttpURLConnection).apply {
                connectTimeout = 4_000
                readTimeout = 30_000
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
            try {
                conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                if (code !in 200..299) {
                    val errText = runCatching { conn.errorStream?.bufferedReader()?.readText() }.getOrNull().orEmpty()
                    throw IllegalStateException("HTTP $code: ${errText.take(200)}")
                }
                val body = conn.inputStream.bufferedReader().readText()
                val root = JSONObject(body)
                val content = root.optJSONArray("choices")
                    ?.optJSONObject(0)
                    ?.optJSONObject("message")
                    ?.optString("content")
                    .orEmpty()
                content.ifBlank { "(empty completion)" }
            } finally {
                conn.disconnect()
            }
        }
    }

    /**
     * Local MCP Tool Bridge strictly jailed inside `filesDir/SnapShared` (prevents path traversal).
     * Supports `list_files`, `read_file`, and `search_text`.
     */
    suspend fun executeMcpWorkspaceTool(
        filesDir: File,
        toolName: String,
        relativePath: String = "",
        query: String = ""
    ): McpWorkspaceToolResult = withContext(Dispatchers.IO) {
        val sharedRoot = SnapShellEngine.sharedDir(filesDir).canonicalFile
        val target = if (relativePath.isBlank()) sharedRoot else File(sharedRoot, relativePath).canonicalFile
        if (!target.path.startsWith(sharedRoot.path)) {
            return@withContext McpWorkspaceToolResult(
                toolName = toolName,
                allowedPath = sharedRoot.path,
                output = "Access denied: MCP workspace tools are strictly scoped to SnapShared/",
                success = false
            )
        }
        when (toolName.lowercase(Locale.ROOT)) {
            "list_files" -> {
                val items = target.listFiles()?.sortedBy { it.name }.orEmpty()
                val listing = items.joinToString("\n") { f ->
                    val kind = if (f.isDirectory) "DIR " else "FILE"
                    "$kind  ${f.name}  (${f.length()} B)"
                }.ifBlank { "(empty directory)" }
                McpWorkspaceToolResult(toolName, target.relativeTo(sharedRoot).path.ifBlank { "." }, listing, true)
            }
            "read_file" -> {
                if (!target.isFile) {
                    McpWorkspaceToolResult(toolName, relativePath, "File not found in SnapShared/", false)
                } else {
                    val text = runCatching { target.readText(Charsets.UTF_8).take(16_000) }.getOrDefault("")
                    McpWorkspaceToolResult(toolName, target.relativeTo(sharedRoot).path, text, true)
                }
            }
            "search_text" -> {
                if (query.isBlank()) {
                    return@withContext McpWorkspaceToolResult(toolName, relativePath, "Query cannot be blank", false)
                }
                val hits = mutableListOf<String>()
                target.walkTopDown().maxDepth(4).filter { it.isFile && it.length() < 512 * 1024L }.forEach { f ->
                    runCatching {
                        f.readLines().forEachIndexed { idx, line ->
                            if (line.contains(query, ignoreCase = true) && hits.size < 40) {
                                hits += "${f.relativeTo(sharedRoot).path}:${idx + 1}: ${line.trim().take(120)}"
                            }
                        }
                    }
                }
                McpWorkspaceToolResult(toolName, relativePath, hits.joinToString("\n").ifBlank { "No matches for '$query'" }, true)
            }
            else -> McpWorkspaceToolResult(toolName, relativePath, "Unknown MCP tool '$toolName'", false)
        }
    }

    /**
     * Deterministic real-time Crash Log Analyzer diagnosing Wine, ARM64EC linker, QEMU, and Linux failures.
     */
    fun analyzeCrashLog(logText: String): CrashAnalysisReport {
        val low = logText.lowercase(Locale.ROOT)
        return when {
            low.contains("cannot locate symbol") && low.contains("liblog.so") -> CrashAnalysisReport(
                severity = "CRITICAL",
                rootCauseTitle = "Android 14+ libc++.so Shadowing Conflict",
                matchedSignature = "liblog.so -> libc++.so symbol mismatch",
                recommendedAction = "Run ARM64EC C++ Audit to quarantine app-private libc++.so shadows while keeping libc++_shared.so."
            )
            low.contains("c000007b") || low.contains("status_invalid_image_format") -> CrashAnalysisReport(
                severity = "HIGH",
                rootCauseTitle = "32-bit / 64-bit DLL Architecture Mismatch (0xc000007b)",
                matchedSignature = "STATUS_INVALID_IMAGE_FORMAT",
                recommendedAction = "Verify ucrtbase.dll and DirectX DLLs across system32 vs syswow64 via Wine v2 Integrity Check."
            )
            low.contains("nodrv_createwindow") || low.contains("failed to load winex11") -> CrashAnalysisReport(
                severity = "HIGH",
                rootCauseTitle = "X11 Display Driver Initialization Failure",
                matchedSignature = "nodrv_CreateWindow / winex11.so",
                recommendedAction = "Confirm SnapVM X11 is listening on 127.0.0.1:0 and verify LD_LIBRARY_PATH X11 client libraries."
            )
            low.contains("signal 9") || low.contains("sigkill") || low.contains("phantom") -> CrashAnalysisReport(
                severity = "HIGH",
                rootCauseTitle = "Android OEM Phantom Process Killer (SIGKILL)",
                matchedSignature = "Signal 9 / Phantom Process",
                recommendedAction = "Enable 'Disable child process restrictions' in Android Developer Options and set Battery to Unrestricted."
            )
            low.contains("exists in filesystem") -> CrashAnalysisReport(
                severity = "HIGH",
                rootCauseTitle = "Pacman File Conflict (exists in filesystem)",
                matchedSignature = "exists in filesystem",
                recommendedAction = "Tap 'Repair Pacman / Keyring' to re-run Pacman with --overwrite '*' over pre-seeded files and complete desktop installation."
            )
            low.contains("keyring is not writable") ||
                low.contains("required key missing from keyring") ||
                low.contains("unknown trust") ||
                low.contains("pgp signature") -> CrashAnalysisReport(
                severity = "HIGH",
                rootCauseTitle = "Pacman GPG Keyring / Signature Failure in PRoot",
                matchedSignature = "keyring is not writable / required key missing",
                recommendedAction = "Tap 'Repair Pacman / Keyring' to set SigLevel = Never + DisableSandbox in /etc/pacman.conf and clear keyring locks."
            )
            low.contains("failed to commit transaction") ||
                low.contains("errors occurred, no packages were upgraded") ||
                low.contains("has no installation candidate") ||
                low.contains("could not get lock") ||
                low.contains("dpkg was interrupted") ||
                low.contains("unable to lock database") ||
                (low.contains("install failed (exit=") && !low.contains("exit=159")) -> CrashAnalysisReport(
                severity = "HIGH",
                rootCauseTitle = "Linux Package Manager Transaction Failure",
                matchedSignature = "Package install / transaction error",
                recommendedAction = "Tap the Recovery Watchdog Repair button to refresh mirrors, clear stale locks, and resume desktop installation."
            )
            low.contains("bad system call") || low.contains("sigsys") || low.contains("exit=159") -> CrashAnalysisReport(
                severity = "HIGH",
                rootCauseTitle = "Android Seccomp PRoot Syscall Block (SIGSYS)",
                matchedSignature = "SIGSYS / exit=159",
                recommendedAction = "Enable PROOT_NO_SECCOMP=1 in Container Config or tap 'Boot Safe Mode (llvmpipe)'."
            )
            low.contains("cannot open display") || low.contains("connection refused") -> CrashAnalysisReport(
                severity = "HIGH",
                rootCauseTitle = "X11 Display Handshake Timeout",
                matchedSignature = "Cannot open display / Connection refused",
                recommendedAction = "Tap 'Retry Provision' to restart the embedded SNAPVM-X11 server and reconnect."
            )
            low.contains("enospc") || low.contains("no space left") -> CrashAnalysisReport(
                severity = "HIGH",
                rootCauseTitle = "Storage Exhaustion (ENOSPC)",
                matchedSignature = "No space left on device",
                recommendedAction = "Open SnapStorage Manager to compact caches/snapshots and free 3x archive headroom."
            )
            low.contains("vk_error") ||
                low.contains("sigsegv") ||
                (low.contains("freedreno") && (low.contains("error") || low.contains("fault"))) -> CrashAnalysisReport(
                severity = "MEDIUM",
                rootCauseTitle = "GPU / Vulkan Driver Fault",
                matchedSignature = "VK_ERROR / SIGSEGV",
                recommendedAction = "Switch container to Safe Mode (llvmpipe) or Native System Vulkan via Universal HAL."
            )
            else -> CrashAnalysisReport(
                severity = "INFO",
                rootCauseTitle = "No Fatal Crash Signature Detected",
                matchedSignature = "Clean / Generic Log",
                recommendedAction = "Export an anonymized diagnostic bundle via 'snap-export' or query local SnapAI for deeper inspection."
            )
        }
    }

    @Volatile
    private var managedAiProcess: Process? = null
    @Volatile
    private var managedAiWatchdogId: String? = null

    fun isManagedLocalAiRunning(): Boolean =
        managedAiProcess?.let { runCatching { it.isAlive }.getOrDefault(false) } == true

    /**
     * Builds the real shell bootstrap script that installs/locates `llama-server` (or `ollama`)
     * inside an ARM64 SnapLinux PRoot container and launches an OpenAI-compatible HTTP server
     * on `127.0.0.1:11434`.
     */
    fun buildLocalLlamaServerSetupCommand(
        pm: SnapLinuxContainerEngine.PackageManagerKind,
        modelPathInGuest: String = "/root/SnapShared/Models"
    ): String {
        val depsInstall = when (pm) {
            SnapLinuxContainerEngine.PackageManagerKind.APK ->
                "apk update && apk add --no-cache git cmake build-base curl curl-dev linux-headers"
            SnapLinuxContainerEngine.PackageManagerKind.APT ->
                "apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y git cmake build-essential curl libcurl4-openssl-dev ca-certificates"
            SnapLinuxContainerEngine.PackageManagerKind.PACMAN ->
                "pacman -Sy --noconfirm --overwrite '*' git cmake base-devel curl"
            SnapLinuxContainerEngine.PackageManagerKind.DNF ->
                "dnf install -y git cmake gcc-c++ make curl libcurl-devel"
        }
        return buildString {
            append("set -e; ")
            append("mkdir -p \"$modelPathInGuest\"; ")
            append("if command -v ollama >/dev/null 2>&1; then ")
            append("echo '[SnapAI] Starting existing ollama serve on 127.0.0.1:11434...'; ")
            append("OLLAMA_HOST=127.0.0.1:11434 exec ollama serve; ")
            append("fi; ")
            append("if ! command -v llama-server >/dev/null 2>&1 && [ ! -x /opt/llama.cpp/build/bin/llama-server ]; then ")
            append("echo '[SnapAI] Installing ARM64 build toolchain & compiling llama.cpp llama-server...'; ")
            append("$depsInstall; ")
            append("mkdir -p /opt && cd /opt; ")
            append("if [ ! -d /opt/llama.cpp ]; then git clone --depth 1 https://github.com/ggml-org/llama.cpp /opt/llama.cpp; fi; ")
            append("cd /opt/llama.cpp && cmake -B build -DGGML_NATIVE=OFF -DLLAMA_BUILD_TESTS=OFF -DLLAMA_BUILD_EXAMPLES=OFF && cmake --build build --target llama-server -j$(nproc 2>/dev/null || echo 4); ")
            append("ln -sf /opt/llama.cpp/build/bin/llama-server /usr/local/bin/llama-server; ")
            append("fi; ")
            append("LLAMA_BIN=$(command -v llama-server || echo /opt/llama.cpp/build/bin/llama-server); ")
            append("GGUF=$(find \"$modelPathInGuest\" -maxdepth 2 -name '*.gguf' 2>/dev/null | head -n 1); ")
            append("if [ -n \"\$GGUF\" ]; then ")
            append("echo \"[SnapAI] Launching llama-server on 127.0.0.1:11434 with \$GGUF...\"; ")
            append("exec \"\$LLAMA_BIN\" --host 127.0.0.1 --port 11434 -m \"\$GGUF\" -c 4096; ")
            append("else ")
            append("echo \"[SnapAI] llama-server built & ready at \$LLAMA_BIN. Drop any .gguf model into ~/SnapShared/Models/ and tap Start Local AI again.\"; ")
            append("fi")
        }
    }

    /**
     * Installs (if needed) and starts the real local ARM64 `llama-server` / Ollama inside [distro]
     * on `127.0.0.1:11434`, streaming live output on `Dispatchers.IO`.
     */
    suspend fun setupAndStartLocalAiServer(
        context: android.content.Context,
        distro: SnapLinuxContainerEngine.InstalledSnapLinuxInstance,
        onLogLine: (String) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        stopLocalAiServer()
        val prootBin = SnapLinuxContainerEngine.ensureProotBinary(context, onLogLine).getOrElse {
            return@withContext Result.failure(it)
        }
        val pm = SnapLinuxContainerEngine.detectPackageManager(distro.rootDir, distro.distro.pkgManager)
        val setupCmd = buildLocalLlamaServerSetupCommand(pm).replace("\r\n", "\n").replace("\r", "\n")
        val guestShell = if (SnapLinuxContainerEngine.hasGuestBinary(distro.rootDir, "bash")) "/bin/bash" else "/bin/sh"
        val aiScriptFile = File(File(distro.rootDir, "usr/local/bin").apply { mkdirs() }, "snap-ai-bootstrap.sh")
        aiScriptFile.writeBytes("#!$guestShell\n$setupCmd\n".toByteArray(Charsets.UTF_8))
        aiScriptFile.setReadable(true, false)
        aiScriptFile.setExecutable(true, false)
        val (cmd, hostEnv) = SnapLinuxContainerEngine.buildProotCommand(
            prootBinary = prootBin,
            filesDir = context.filesDir,
            cacheDir = context.cacheDir,
            distroRoot = distro.rootDir,
            guestCommand = listOf(guestShell, "/usr/local/bin/snap-ai-bootstrap.sh")
        )
        onLogLine("[SnapAI] Bootstrapping local AI server in ${distro.distro.displayName} (${pm.binary})...")
        runCatching {
            val pb = ProcessBuilder(cmd)
            pb.redirectErrorStream(true)
            pb.environment().putAll(hostEnv)
            val proc = pb.start()
            managedAiProcess = proc
            val wid = "snapai_server_${System.currentTimeMillis()}"
            managedAiWatchdogId = wid
            SessionProcessWatchdog.register(
                id = wid,
                domain = SessionProcessWatchdog.EngineDomain.SNAPAI,
                label = "SnapAI Local Server (127.0.0.1:11434)",
                process = proc,
                loopbackPorts = listOf(11434)
            )
            proc.inputStream.bufferedReader().useLines { lines ->
                lines.forEach { line -> onLogLine(line) }
            }
            val exitCode = proc.waitFor()
            SessionProcessWatchdog.unregister(wid)
            managedAiWatchdogId = null
            managedAiProcess = null
            if (exitCode == 0) {
                "Local AI setup/server exited cleanly."
            } else {
                throw IllegalStateException("Local AI server exited with code $exitCode")
            }
        }
    }

    fun stopLocalAiServer() {
        val p = managedAiProcess
        managedAiProcess = null
        if (p != null) {
            runCatching {
                if (p.isAlive) p.destroy()
                if (p.isAlive) p.destroyForcibly()
            }
        }
        managedAiWatchdogId?.let { SessionProcessWatchdog.unregister(it) }
        managedAiWatchdogId = null
    }
}
