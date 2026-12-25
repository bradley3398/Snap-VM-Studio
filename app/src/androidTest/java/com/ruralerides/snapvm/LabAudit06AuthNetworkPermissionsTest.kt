package com.ruralerides.snapvm

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruralerides.snapvm.core.audio.SnapAudioEngine
import com.ruralerides.snapvm.engine.RootfsSafeIo
import com.ruralerides.snapvm.engine.SnapApiBridgeServer
import com.ruralerides.snapvm.engine.SnappyCloudClient
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters

/**
 * Exhaustive Real-Device Instrumentation Audit — Matrix 6: Auth, Network & Permissions (14 cases).
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class LabAudit06AuthNetworkPermissionsTest {

    private val context: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private val suiteName = "LabAudit06AuthNetworkPermissionsTest"

    @Test
    fun case01_SnapApiAuth_MissingHeaderReturns401() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case01_MissingAuth401", "auth_network") { notes ->
            val port = SnapApiBridgeServer.start(context)
            try {
                val (code, _) = SnapLabAuditHarness.httpRequest("http://127.0.0.1:$port/v1/telemetry")
                assertEquals(401, code)
                notes["statusCode"] = code.toString()
            } finally {
                SnapApiBridgeServer.stop()
            }
        }
    }

    @Test
    fun case02_SnapApiAuth_MalformedAndEmptyBearerTokensReturn401() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case02_MalformedAuth401", "auth_network") { notes ->
            val port = SnapApiBridgeServer.start(context)
            try {
                listOf("", "Bearer ", "Basic dXNlcjpwYXNz", "Bearer invalid_token_123").forEach { headerVal ->
                    val (code, _) = SnapLabAuditHarness.httpRequest(
                        "http://127.0.0.1:$port/v1/telemetry",
                        headers = mapOf("Authorization" to headerVal)
                    )
                    assertEquals("Malformed header '$headerVal' must return 401", 401, code)
                }
                notes["malformedRejected"] = "4"
            } finally {
                SnapApiBridgeServer.stop()
            }
        }
    }

    @Test
    fun case03_SnapApiAuth_ExpiredTokenAfterRestartRotationReturns401() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case03_ExpiredToken401", "auth_network") { notes ->
            SnapApiBridgeServer.start(context)
            val staleToken = SnapApiBridgeServer.sessionToken
            SnapApiBridgeServer.stop()
            val port = SnapApiBridgeServer.start(context)
            try {
                assertNotEquals("Token must rotate on server restart", staleToken, SnapApiBridgeServer.sessionToken)
                val (code, _) = SnapLabAuditHarness.httpRequest(
                    "http://127.0.0.1:$port/v1/telemetry",
                    headers = mapOf("Authorization" to "Bearer $staleToken")
                )
                assertEquals(401, code)
                notes["staleRejected"] = "true"
            } finally {
                SnapApiBridgeServer.stop()
            }
        }
    }

    @Test
    fun case04_SnapApiAuth_ValidBearerTokenReturns200() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case04_ValidBearer200", "auth_network") { notes ->
            val port = SnapApiBridgeServer.start(context)
            try {
                val (code, body) = SnapLabAuditHarness.httpRequest(
                    "http://127.0.0.1:$port/v1/telemetry",
                    headers = mapOf("Authorization" to "Bearer ${SnapApiBridgeServer.sessionToken}")
                )
                assertEquals(200, code)
                assertTrue(body.contains("batteryPercent"))
                notes["bearerOk"] = "true"
            } finally {
                SnapApiBridgeServer.stop()
            }
        }
    }

    @Test
    fun case05_SnapApiAuth_ValidAltHeaderTokenReturns200() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case05_ValidAltToken200", "auth_network") { notes ->
            val port = SnapApiBridgeServer.start(context)
            try {
                val (code, body) = SnapLabAuditHarness.httpRequest(
                    "http://127.0.0.1:$port/v1/telemetry",
                    headers = mapOf("X-SnapAPI-Token" to SnapApiBridgeServer.sessionToken)
                )
                assertEquals(200, code)
                assertTrue(body.contains("thermalStatus"))
                notes["altTokenOk"] = "true"
            } finally {
                SnapApiBridgeServer.stop()
            }
        }
    }

    @Test
    fun case06_SnapApiAuth_DualTokenConflictMatrix() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case06_DualTokenMatrix", "auth_network") { notes ->
            val port = SnapApiBridgeServer.start(context)
            try {
                val token = SnapApiBridgeServer.sessionToken
                // Wrong Bearer + Valid X-SnapAPI-Token -> accepted via alt token
                val (c1, _) = SnapLabAuditHarness.httpRequest(
                    "http://127.0.0.1:$port/v1/telemetry",
                    headers = mapOf("Authorization" to "Bearer wrong", "X-SnapAPI-Token" to token)
                )
                // Valid Bearer + Wrong X-SnapAPI-Token -> accepted via bearer
                val (c2, _) = SnapLabAuditHarness.httpRequest(
                    "http://127.0.0.1:$port/v1/telemetry",
                    headers = mapOf("Authorization" to "Bearer $token", "X-SnapAPI-Token" to "wrong")
                )
                // Both wrong -> 401
                val (c3, _) = SnapLabAuditHarness.httpRequest(
                    "http://127.0.0.1:$port/v1/telemetry",
                    headers = mapOf("Authorization" to "Bearer wrong", "X-SnapAPI-Token" to "wrong")
                )
                assertEquals(200, c1)
                assertEquals(200, c2)
                assertEquals(401, c3)
                notes["dualMatrix"] = "$c1/$c2/$c3"
            } finally {
                SnapApiBridgeServer.stop()
            }
        }
    }

    @Test
    fun case07_ConstantTimeEquals_EdgeCasesAndSingleBitMismatch() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case07_ConstantTimeEquals", "auth_network") { notes ->
            assertTrue(RootfsSafeIo.constantTimeEquals("abc123", "abc123"))
            assertFalse(RootfsSafeIo.constantTimeEquals("abc123", "abc124"))
            assertFalse(RootfsSafeIo.constantTimeEquals("abc123", "abc12"))
            assertFalse(RootfsSafeIo.constantTimeEquals("", "a"))
            assertFalse("Empty expected token must fail closed", RootfsSafeIo.constantTimeEquals("", ""))
            notes["ctEqualsOk"] = "true"
        }
    }

    @Test
    fun case08_ConnectivityManager_LiveOnlineMeteredCaptiveProbeSafe() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case08_ConnectivityProbe", "auth_network") { notes ->
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            assertNotNull(cm)
            val metered = cm!!.isActiveNetworkMetered
            val caps = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) cm.getNetworkCapabilities(cm.activeNetwork) else null
            val hasInternet = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
            val isCaptive = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL) == true
            notes["metered"] = metered.toString()
            notes["hasInternet"] = hasInternet.toString()
            notes["isCaptive"] = isCaptive.toString()
        }
    }

    @Test
    fun case09_OfflineUnreachableHost_FailsWithinBoundedConnectTimeout() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case09_OfflineTimeout", "auth_network") { notes ->
            // Non-routable RFC 5737 TEST-NET-1 endpoint with tight 350ms connect timeout
            val t0 = System.currentTimeMillis()
            val result = runCatching {
                SnapLabAuditHarness.httpRequest("http://192.0.2.1:81/probe", connectTimeoutMs = 350, readTimeoutMs = 350)
            }
            val elapsed = System.currentTimeMillis() - t0
            assertTrue("Unreachable host must fail cleanly rather than succeeding", result.isFailure)
            assertTrue("Connect timeout must bound elapsed time (< 5000ms, got $elapsed)", elapsed < 5_000L)
            notes["timeoutMs"] = elapsed.toString()
        }
    }

    @Test
    fun case10_CaptivePortal302And503MockResponse_HandledCleanly() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case10_Captive302And503", "auth_network") { notes ->
            ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { ss ->
                val port = ss.localPort
                val responder = Thread {
                    repeat(2) { idx ->
                        runCatching {
                            ss.accept().use { client ->
                                client.getInputStream().read(ByteArray(512))
                                val resp = if (idx == 0) {
                                    "HTTP/1.1 302 Found\r\nLocation: http://captive.local/login\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                                } else {
                                    "HTTP/1.1 503 Service Unavailable\r\nContent-Length: 4\r\nConnection: close\r\n\r\nbusy"
                                }
                                client.getOutputStream().write(resp.toByteArray(Charsets.UTF_8))
                                client.getOutputStream().flush()
                            }
                        }
                    }
                }.apply { isDaemon = true; start() }

                val c1 = (java.net.URL("http://127.0.0.1:$port/captive").openConnection() as java.net.HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 1500
                    readTimeout = 1500
                }.let { conn -> try { conn.responseCode } finally { conn.disconnect() } }
                val (c2, _) = SnapLabAuditHarness.httpRequest("http://127.0.0.1:$port/retry", connectTimeoutMs = 1500, readTimeoutMs = 1500)
                responder.join(2000L)
                assertEquals(302, c1)
                assertEquals(503, c2)
                notes["mockCodes"] = "$c1,$c2"
            }
        }
    }

    @Test
    fun case11_SnappyCloudClient_SparkPlanInvariantsAndReasoningDepthFallback() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case11_SnappySparkInvariants", "auth_network") { notes ->
            assertTrue("SnappyCloudClient must enforce Spark Plan Free Tier only", SnappyCloudClient.SPARK_PLAN_ONLY)
            assertTrue(SnappyCloudClient.SUPPORTED_MODELS.isNotEmpty())
            assertFalse(SnappyCloudClient.SUPPORTED_MODELS.any { it.contains("pro", ignoreCase = true) })
            assertEquals(SnappyCloudClient.ReasoningDepth.BALANCED, SnappyCloudClient.ReasoningDepth.fromId(null))
            assertEquals(SnappyCloudClient.ReasoningDepth.BALANCED, SnappyCloudClient.ReasoningDepth.fromId("unknown_mode"))
            notes["models"] = SnappyCloudClient.SUPPORTED_MODELS.joinToString(",")
        }
    }

    @Test
    fun case12_RuntimePermissionAudit_CheckSelfPermissionNeverThrows() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case12_RuntimePermAudit", "permissions") { notes ->
            val perms = listOf(
                Manifest.permission.RECORD_AUDIO,
                Manifest.permission.CAMERA,
                Manifest.permission.POST_NOTIFICATIONS,
                Manifest.permission.BLUETOOTH_CONNECT
            )
            val statuses = perms.associateWith { perm ->
                ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
            }
            statuses.forEach { (k, v) -> notes[k.substringAfterLast('.')] = v.toString() }
            assertEquals(perms.size, statuses.size)
        }
    }

    @Test
    fun case13_MicCaptureWithRevokedOrGrantedPermission_ZeroUncaughtExceptions() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case13_MicPermGraceful", "permissions") { notes ->
            val tmpDir = File(context.cacheDir, "test_lab_mic_perm").apply { deleteRecursively(); mkdirs() }
            val eng = SnapAudioEngine(tmpDir)
            try {
                val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED
                val started = eng.startMicCaptureIfPermitted(context, 48000)
                if (!granted) {
                    assertFalse("Denied RECORD_AUDIO must cleanly refuse mic capture", started)
                    assertNotNull(eng.state.value.lastError)
                }
                notes["recordAudioGranted"] = granted.toString()
                notes["micStarted"] = started.toString()
            } finally {
                eng.stop()
                tmpDir.deleteRecursively()
            }
        }
    }

    @Test
    fun case14_PlayCreatorTrackPolicy_ZeroProhibitedStoragePermissionsDeclared() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case14_PlayPolicyPerms", "permissions") { notes ->
            val pkgInfo = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
            val declared = pkgInfo.requestedPermissions?.toSet().orEmpty()
            val forbidden = setOf(
                "android.permission.READ_EXTERNAL_STORAGE",
                "android.permission.WRITE_EXTERNAL_STORAGE",
                "android.permission.MANAGE_EXTERNAL_STORAGE",
                "android.permission.READ_MEDIA_IMAGES",
                "android.permission.READ_MEDIA_VIDEO"
            )
            val overlap = declared.intersect(forbidden)
            assertTrue("Prohibited broad storage permissions found in manifest: $overlap", overlap.isEmpty())
            notes["declaredPermCount"] = declared.size.toString()
        }
    }
}
