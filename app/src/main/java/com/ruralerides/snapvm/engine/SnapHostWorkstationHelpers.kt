package com.ruralerides.snapvm.engine

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.speech.RecognizerIntent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

/**
 * Persists lightweight JPEG preview thumbnails for QMP snapshots so the
 * Android Visual Snapshot Time-Machine shows real visual state previews.
 */
class VmSnapshotThumbnailStore(private val baseDir: File) {

    private fun fileFor(vmId: Int, tag: String): File {
        val safe = tag.replace(Regex("[^A-Za-z0-9._-]"), "_").take(64).ifBlank { "snap" }
        return File(File(baseDir, "vm_$vmId"), "$safe.jpg")
    }

    fun saveThumbnail(vmId: Int, tag: String, bitmap: Bitmap): File? {
        val out = fileFor(vmId, tag)
        return runCatching {
            out.parentFile?.mkdirs()
            val maxDim = 320
            val scale = minOf(1f, maxDim.toFloat() / maxOf(bitmap.width, bitmap.height).coerceAtLeast(1))
            val scaled = if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    bitmap,
                    (bitmap.width * scale).toInt().coerceAtLeast(1),
                    (bitmap.height * scale).toInt().coerceAtLeast(1),
                    true
                )
            } else bitmap
            ByteArrayOutputStream().use { bos ->
                scaled.compress(Bitmap.CompressFormat.JPEG, 78, bos)
                FileOutputStream(out).use { it.write(bos.toByteArray()) }
            }
            if (scaled !== bitmap) scaled.recycle()
            out
        }.getOrNull()
    }

    fun saveRawBytes(vmId: Int, tag: String, jpegBytes: ByteArray): File? {
        if (jpegBytes.isEmpty() || jpegBytes.size > 2 * 1024 * 1024) return null
        val out = fileFor(vmId, tag)
        return runCatching {
            out.parentFile?.mkdirs()
            FileOutputStream(out).use { it.write(jpegBytes) }
            out
        }.getOrNull()
    }

    fun getThumbnail(vmId: Int, tag: String): File? = fileFor(vmId, tag).takeIf { it.isFile }

    fun deleteThumbnail(vmId: Int, tag: String): Boolean = runCatching { fileFor(vmId, tag).delete() }.getOrDefault(false)
}

/**
 * Saves VM screenshots into Pictures/SnapVM via MediaStore (scoped storage compliant)
 * and resolves video recording destinations inside Movies/SnapVM.
 */
object VmScreenCaptureRecorder {

    fun saveScreenshot(context: Context, bitmap: Bitmap, label: String = "snapvm"): String? {
        val safe = UniversalExternalStorageBridge.sanitizeFileName("${label}_${System.currentTimeMillis()}.png")
            ?: "snapvm_${System.currentTimeMillis()}.png"
        return runCatching {
            val bos = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, bos)
            val bytes = bos.toByteArray()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, safe)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/SnapVM")
                }
                val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return@runCatching null
                context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                uri.toString()
            } else {
                val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "SnapVM").apply { mkdirs() }
                val f = File(dir, safe)
                FileOutputStream(f).use { it.write(bytes) }
                f.absolutePath
            }
        }.getOrNull()
    }

    fun createClipOutputFile(context: Context, label: String = "snapvm_clip"): File {
        val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES), "SnapVM").apply { mkdirs() }
        val safe = UniversalExternalStorageBridge.sanitizeFileName("${label}_${System.currentTimeMillis()}.mp4")
            ?: "snapvm_clip.mp4"
        return File(dir, safe)
    }
}

/**
 * Pins any VM directly to the Android home screen using ShortcutManagerCompat.
 */
object VmHomeShortcutPinner {

    const val ACTION_LAUNCH_PINNED_VM = "com.ruralerides.snapvm.ACTION_LAUNCH_PINNED_VM"
    const val EXTRA_VM_ID = "extra_vm_id"

    fun pinVm(context: Context, vmId: Int, vmName: String, iconResId: Int): Boolean {
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) return false
        val launchIntent = Intent(ACTION_LAUNCH_PINNED_VM).apply {
            setPackage(context.packageName)
            putExtra(EXTRA_VM_ID, vmId)
        }
        val shortcut = ShortcutInfoCompat.Builder(context, "snapvm_pinned_$vmId")
            .setShortLabel(vmName.take(24).ifBlank { "SnapVM #$vmId" })
            .setLongLabel("Launch $vmName")
            .setIcon(IconCompat.createWithResource(context, iconResId))
            .setIntent(launchIntent)
            .build()
        return runCatching {
            ShortcutManagerCompat.requestPinShortcut(context, shortcut, null)
        }.getOrDefault(false)
    }
}

/**
 * Customizable touch macro deck persisted in SharedPreferences (or in-memory for tests).
 */
data class VmMacroButton(
    val id: String,
    val label: String,
    val keyChord: String
)

class VmMacroDeckStore(private val prefs: SharedPreferences? = null) {

    @Volatile
    private var macros: List<VmMacroButton> = load()

    private fun load(): List<VmMacroButton> {
        val raw = prefs?.getString(KEY_MACROS, null) ?: return DEFAULT_MACROS
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        VmMacroButton(
                            id = o.getString("id"),
                            label = o.getString("label"),
                            keyChord = o.getString("chord")
                        )
                    )
                }
            }.ifEmpty { DEFAULT_MACROS }
        }.getOrDefault(DEFAULT_MACROS)
    }

    fun list(): List<VmMacroButton> = macros

    fun save(updated: List<VmMacroButton>) {
        val bounded = updated.take(12)
        macros = bounded
        val arr = JSONArray()
        for (m in bounded) {
            arr.put(JSONObject().put("id", m.id).put("label", m.label).put("chord", m.keyChord))
        }
        prefs?.edit()?.putString(KEY_MACROS, arr.toString())?.apply()
    }

    fun addOrReplace(button: VmMacroButton) {
        val next = macros.filterNot { it.id == button.id } + button
        save(next)
    }

    fun remove(id: String) {
        save(macros.filterNot { it.id == id })
    }

    companion object {
        private const val PREFS_NAME = "snapvm_macro_deck"
        private const val KEY_MACROS = "macro_buttons_json"

        val DEFAULT_MACROS = listOf(
            VmMacroButton("cad", "Ctrl+Alt+Del", "ctrl-alt-delete"),
            VmMacroButton("alttab", "Alt+Tab", "alt-tab"),
            VmMacroButton("winr", "Win+R", "meta_l-r"),
            VmMacroButton("wind", "Desktop", "meta_l-d"),
            VmMacroButton("taskmgr", "Task Mgr", "ctrl-shift-esc")
        )

        fun create(context: Context): VmMacroDeckStore =
            VmMacroDeckStore(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE))
    }
}

/**
 * Handles Android Share-Sheet ACTION_SEND / ACTION_SEND_MULTIPLE payloads and
 * stages them cleanly inside snap_shared_fabric for immediate guest access.
 */
object VmShareSheetRouter {

    data class SharedResult(val importedCount: Int, val textPayload: String?, val fileNames: List<String>)

    fun handleSendIntent(context: Context, intent: Intent, sharedFabricDir: File): SharedResult {
        val action = intent.action ?: return SharedResult(0, null, emptyList())
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) {
            return SharedResult(0, null, emptyList())
        }
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)?.takeIf { it.isNotBlank() }
        val uris = mutableListOf<Uri>()
        if (action == Intent.ACTION_SEND) {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)?.let { uris.add(it) }
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.let { uris.addAll(it) }
        }
        val imported = mutableListOf<String>()
        for ((idx, uri) in uris.take(12).withIndex()) {
            val name = uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { "shared_$idx" } ?: "shared_$idx"
            val saved = UniversalExternalStorageBridge.importDocumentToLocalDir(context, uri, name, sharedFabricDir)
            if (saved != null) imported.add(saved.name)
        }
        return SharedResult(imported.size, text, imported)
    }
}

/**
 * Standard Android speech recognition intent builder for voice-to-Windows dictation.
 */
object VmVoiceDictationHelper {

    fun createDictationIntent(prompt: String = "Speak text to type into Windows"): Intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PROMPT, prompt)
        }

    fun extractBestText(data: Intent?): String? =
        data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            ?.firstOrNull()
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
}
