package com.ruralerides.snapvm.engine

/**
 * Pure-JVM 2FA / OTP verification code extractor with a strict 90-second in-memory TTL.
 * Never writes extracted codes to disk or logcat.
 */
class SnapOtpExtractor(
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    data class OtpEntry(
        val code: String,
        val sourceApp: String,
        val capturedAtMs: Long,
        val expiresAtMs: Long
    )

    @Volatile
    private var latest: OtpEntry? = null

    fun ingest(text: String, sourceApp: String = "Message"): OtpEntry? {
        val code = extractCode(text) ?: return null
        val now = clockMs()
        val entry = OtpEntry(
            code = code,
            sourceApp = sourceApp.take(40),
            capturedAtMs = now,
            expiresAtMs = now + TTL_MS
        )
        latest = entry
        return entry
    }

    fun peekActive(): OtpEntry? {
        val cur = latest ?: return null
        if (clockMs() > cur.expiresAtMs) {
            latest = null
            return null
        }
        return cur
    }

    fun consume(): OtpEntry? {
        val active = peekActive() ?: return null
        latest = null
        return active
    }

    fun clear() {
        latest = null
    }

    companion object {
        const val TTL_MS = 90_000L

        private val CONTEXT_KEYWORDS = Regex(
            "(?i)\\b(code|otp|verification|verify|passcode|pin|one[- ]time|2fa|token|security|login|auth)\\b"
        )
        private val CODE_AFTER_HINT = Regex(
            "(?i)(?:code|otp|verification|passcode|pin|token)[^0-9]{0,20}\\b(\\d{4,8})\\b"
        )
        private val CODE_BEFORE_HINT = Regex(
            "(?i)\\b(\\d{4,8})\\b[^0-9]{0,24}(?:is your|verification|security|login|one[- ]time|code|otp)"
        )
        private val HYPHENATED_CODE = Regex("\\b(\\d{3})-(\\d{3})\\b")

        fun extractCode(raw: String): String? {
            if (raw.isBlank() || raw.length > 2048) return null
            if (!CONTEXT_KEYWORDS.containsMatchIn(raw)) return null

            HYPHENATED_CODE.find(raw)?.let { m ->
                return m.groupValues[1] + m.groupValues[2]
            }
            CODE_AFTER_HINT.find(raw)?.let { m ->
                val c = m.groupValues[1]
                if (!looksLikeYear(c)) return c
            }
            CODE_BEFORE_HINT.find(raw)?.let { m ->
                val c = m.groupValues[1]
                if (!looksLikeYear(c)) return c
            }
            return null
        }

        private fun looksLikeYear(digits: String): Boolean {
            if (digits.length != 4) return false
            val v = digits.toIntOrNull() ?: return false
            return v in 1990..2035
        }
    }
}
