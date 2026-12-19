package com.ruralerides.snapvm.engine

import android.content.Context
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.URI
import java.util.concurrent.TimeUnit

data class RemoteHttpIsoProbeResult(
    val validUrl: Boolean,
    val curlSupportedInQemu: Boolean,
    val contentLengthBytes: Long? = null,
    val rangeSupported: Boolean = false,
    val qemuBlockSpec: String = "",
    val message: String
)

/**
 * Validates HTTP/HTTPS URLs for zero-download QEMU remote ISO streaming via the `curl` block driver,
 * checks whether bundled QEMU ELF libraries support `curl`/`https`, and constructs QEMU's `json:{}`
 * drive specification (`file.driver=https`, `file.force-range=true`).
 */
object RemoteHttpIsoValidator {

    private val client = SnapNetworkDnsResolver.newClientBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    fun isValidHttpOrHttpsUrl(raw: String): Boolean {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("https://", ignoreCase = true) &&
            !trimmed.startsWith("http://", ignoreCase = true)
        ) {
            return false
        }
        return try {
            val uri = URI(trimmed)
            !uri.host.isNullOrBlank()
        } catch (_: Exception) {
            false
        }
    }

    fun buildQemuJsonBlockSpec(url: String): String {
        val trimmed = url.trim()
        val driver = if (trimmed.startsWith("http://", ignoreCase = true)) "http" else "https"
        val escapedUrl = trimmed.replace("\\", "\\\\").replace("\"", "\\\"")
        return """json:{"file.driver":"$driver","file.url":"$escapedUrl","file.force-range":true}"""
    }

    fun probeCurlBlockDriverSupport(context: Context): Boolean {
        val nativeDir = context.applicationInfo.nativeLibraryDir ?: return false
        val qemuImg = File(nativeDir, "libqemu-img.so")
        val libCurl = File(nativeDir, "libcurl.so")
        if (libCurl.exists()) return true
        if (!QemuVirtualizationEngine.isValidElfBinary(qemuImg)) return false
        return try {
            val env = NativeProcessEnvironment.buildBaseEnvironment(nativeDir, context.cacheDir, context.filesDir)
            val pb = ProcessBuilder(qemuImg.absolutePath, "--help")
            pb.redirectErrorStream(true)
            pb.environment().putAll(env)
            val proc = pb.start()
            val finished = proc.waitFor(3, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                false
            } else {
                val out = proc.inputStream.bufferedReader().readText().lowercase()
                out.contains("https") || out.contains("curl")
            }
        } catch (_: Exception) {
            false
        }
    }

    fun validateRemoteIso(context: Context, url: String): RemoteHttpIsoProbeResult {
        val trimmed = url.trim()
        if (!isValidHttpOrHttpsUrl(trimmed)) {
            return RemoteHttpIsoProbeResult(
                validUrl = false,
                curlSupportedInQemu = false,
                message = "Enter a valid http:// or https:// direct ISO URL."
            )
        }
        val curlSupported = probeCurlBlockDriverSupport(context)
        if (!curlSupported) {
            return RemoteHttpIsoProbeResult(
                validUrl = true,
                curlSupportedInQemu = false,
                qemuBlockSpec = buildQemuJsonBlockSpec(trimmed),
                message = "Bundled QEMU binary was built without libcurl (`https` block driver). Download the ISO in Hub or pass custom flags if testing an external build."
            )
        }
        return try {
            val req = Request.Builder()
                .url(trimmed)
                .head()
                .header("User-Agent", "SnapVM-Studio-QEMU")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return RemoteHttpIsoProbeResult(
                        validUrl = true,
                        curlSupportedInQemu = true,
                        qemuBlockSpec = buildQemuJsonBlockSpec(trimmed),
                        message = "Server returned HTTP ${resp.code}. Verify the direct ISO URL."
                    )
                }
                val acceptRanges = resp.header("Accept-Ranges")?.lowercase() == "bytes"
                val len = resp.header("Content-Length")?.toLongOrNull()
                RemoteHttpIsoProbeResult(
                    validUrl = true,
                    curlSupportedInQemu = true,
                    contentLengthBytes = len,
                    rangeSupported = acceptRanges,
                    qemuBlockSpec = buildQemuJsonBlockSpec(trimmed),
                    message = buildString {
                        append("Remote ISO verified (${if (len != null && len > 0) DiskImageParser.formatSize(len) else "chunked"})")
                        if (!acceptRanges) append(" • Warning: HTTP Range header not advertised")
                    }
                )
            }
        } catch (e: Exception) {
            RemoteHttpIsoProbeResult(
                validUrl = true,
                curlSupportedInQemu = curlSupported,
                qemuBlockSpec = buildQemuJsonBlockSpec(trimmed),
                message = "URL probe failed (${e.message ?: "offline"}) — URL syntax is valid."
            )
        }
    }
}
