package com.ruralerides.snapvm.engine

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

/**
 * Modular XRender 0.11 protocol & rasterization engine for [WinlatorXServer].
 *
 * Implements the real X11 `RENDER` extension used by GTK3, Cairo, Pango/FreeType, XFCE4,
 * Qt5/6, Electron, and Firefox so Linux desktop apps render antialiased glyphs, alpha-blended
 * icons, gradients, rounded paths, and translucent panels directly onto Android Canvas/Bitmaps
 * without falling back to slow `GetImage` -> CPU blend -> `PutImage` round-trips.
 */
internal class XRenderEngine(
    private val resolveDrawableBitmap: (Int) -> Bitmap?,
    private val drawToDrawable: (Int, (Canvas) -> Unit) -> Unit,
    private val isWindowMapped: (Int) -> Boolean,
    private val scheduleRecomposite: () -> Unit,
    private val trueColorVisualId: Int,
    private val argbVisualId: Int,
    private val isOpaqueDrawable: (Int) -> Boolean = { false }
) {

    enum class PictureKind {
        DRAWABLE,
        SOLID_FILL,
        LINEAR_GRADIENT,
        RADIAL_GRADIENT
    }

    data class XPicture(
        val id: Int,
        val kind: PictureKind,
        val drawableId: Int = 0,
        val formatId: Int = PICTFORMAT_ARGB32,
        var repeatMode: Int = 0, // 0=None, 1=Normal, 2=Pad, 3=Reflect
        var alphaMap: Int = 0,
        var clipOriginX: Int = 0,
        var clipOriginY: Int = 0,
        var clipRects: List<Rect>? = null,
        var solidColor: Int = Color.TRANSPARENT,
        var linearStart: Pair<Float, Float>? = null,
        var linearEnd: Pair<Float, Float>? = null,
        var radialInner: Triple<Float, Float, Float>? = null,
        var radialOuter: Triple<Float, Float, Float>? = null,
        var gradientStops: FloatArray? = null,
        var gradientColors: IntArray? = null,
        var filterName: String = "nearest",
        var transformMatrix: Matrix? = null,
        var retainedBitmap: Bitmap? = null
    )

    data class XGlyph(
        val id: Int,
        val width: Int,
        val height: Int,
        val xOrigin: Int,
        val yOrigin: Int,
        val xOff: Int,
        val yOff: Int,
        val bitmap: Bitmap?
    )

    data class XGlyphSet(
        val id: Int,
        val formatId: Int,
        val glyphs: ConcurrentHashMap<Int, XGlyph> = ConcurrentHashMap()
    )

    private val pictures = ConcurrentHashMap<Int, XPicture>()
    private val glyphSets = ConcurrentHashMap<Int, XGlyphSet>()
    private val renderOpsCounter = AtomicLong(0L)

    private val xfermodeCache: java.util.EnumMap<PorterDuff.Mode, PorterDuffXfermode> =
        java.util.EnumMap<PorterDuff.Mode, PorterDuffXfermode>(PorterDuff.Mode::class.java).apply {
            PorterDuff.Mode.entries.forEach { mode -> put(mode, PorterDuffXfermode(mode)) }
        }

    private fun cachedXfermode(mode: PorterDuff.Mode): PorterDuffXfermode =
        xfermodeCache[mode] ?: PorterDuffXfermode(mode)

    private val scratchPaint: ThreadLocal<Paint> = ThreadLocal.withInitial { Paint() }
    private val scratchSrcRect: ThreadLocal<Rect> = ThreadLocal.withInitial { Rect() }
    private val scratchDstRect: ThreadLocal<Rect> = ThreadLocal.withInitial { Rect() }
    private val scratchLayerRectF: ThreadLocal<RectF> = ThreadLocal.withInitial { RectF() }

    fun totalRenderOps(): Long = renderOpsCounter.get()

    fun clear() {
        pictures.values.forEach { pic ->
            pic.retainedBitmap?.let { if (!it.isRecycled) it.recycle() }
            pic.retainedBitmap = null
        }
        pictures.clear()
        glyphSets.values.forEach { set ->
            set.glyphs.values.forEach { g ->
                g.bitmap?.let { if (!it.isRecycled) it.recycle() }
            }
            set.glyphs.clear()
        }
        glyphSets.clear()
    }

    /**
     * Per the XRender spec, a Picture holds a reference to its backing Pixmap until `RenderFreePicture`.
     * Snapshot [srcBmp] onto any active Picture referencing [pixmapId] before `FreePixmap` recycles it.
     */
    fun retainBitmapForFreedPixmap(pixmapId: Int, srcBmp: Bitmap) {
        if (srcBmp.isRecycled) return
        for (pic in pictures.values) {
            if (pic.kind == PictureKind.DRAWABLE && pic.drawableId == pixmapId) {
                val copy = runCatching { srcBmp.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull() ?: continue
                pic.retainedBitmap?.let { old -> if (!old.isRecycled) old.recycle() }
                pic.retainedBitmap = copy
            }
        }
    }

    private fun resolvePictureBitmap(pic: XPicture): Bitmap? {
        if (pic.kind != PictureKind.DRAWABLE) return null
        return resolveDrawableBitmap(pic.drawableId)?.takeUnless { it.isRecycled }
            ?: pic.retainedBitmap?.takeUnless { it.isRecycled }
    }

    /**
     * Dispatches a `RENDER` extension request (`opcode == RENDER_OPCODE`, `minor == dataByte`).
     * Returns a reply packet byte array if the minor opcode produces an X11 reply, or `null` for void requests.
     */
    fun handleRequest(
        minorOpcode: Int,
        body: ByteArray,
        seq: Int,
        byteOrder: ByteOrder
    ): ByteArray? {
        val bb = ByteBuffer.wrap(body).order(byteOrder)
        return when (minorOpcode) {
            0 -> buildQueryVersionReply(byteOrder, seq)
            1 -> buildQueryPictFormatsReply(byteOrder, seq)
            2 -> buildEmptyPictIndexValuesReply(byteOrder, seq)
            4 -> { // RenderCreatePicture
                if (body.size >= 16) {
                    val pid = bb.int
                    val drawable = bb.int
                    val format = bb.int
                    val mask = bb.int
                    val pic = XPicture(
                        id = pid,
                        kind = PictureKind.DRAWABLE,
                        drawableId = drawable,
                        formatId = format
                    )
                    applyPictureMask(pic, mask, bb)
                    pictures[pid] = pic
                }
                null
            }
            5 -> { // RenderChangePicture
                if (body.size >= 8) {
                    val pid = bb.int
                    val mask = bb.int
                    pictures[pid]?.let { applyPictureMask(it, mask, bb) }
                }
                null
            }
            6 -> { // RenderSetPictureClipRectangles
                if (body.size >= 8) {
                    val pid = bb.int
                    val clipX = bb.short.toInt()
                    val clipY = bb.short.toInt()
                    val rects = ArrayList<Rect>()
                    while (bb.remaining() >= 8) {
                        val rx = bb.short.toInt()
                        val ry = bb.short.toInt()
                        val rw = bb.short.toInt() and 0xFFFF
                        val rh = bb.short.toInt() and 0xFFFF
                        rects.add(Rect(rx, ry, rx + rw, ry + rh))
                    }
                    pictures[pid]?.let { pic ->
                        pic.clipOriginX = clipX
                        pic.clipOriginY = clipY
                        pic.clipRects = rects
                    }
                }
                null
            }
            7 -> { // RenderFreePicture
                if (body.size >= 4) {
                    pictures.remove(bb.int)?.let { removed ->
                        removed.retainedBitmap?.let { if (!it.isRecycled) it.recycle() }
                        removed.retainedBitmap = null
                    }
                }
                null
            }
            8 -> { // RenderComposite
                handleComposite(bb)
                null
            }
            10 -> { // RenderTrapezoids
                handleTrapezoids(bb)
                null
            }
            11 -> { // RenderTriangles
                handleTriangles(bb)
                null
            }
            17 -> { // RenderCreateGlyphSet
                if (body.size >= 8) {
                    val gsid = bb.int
                    val fmt = bb.int
                    glyphSets[gsid] = XGlyphSet(gsid, fmt)
                }
                null
            }
            18 -> { // RenderReferenceGlyphSet
                if (body.size >= 8) {
                    val gsid = bb.int
                    val existing = bb.int
                    glyphSets[existing]?.let { src ->
                        glyphSets[gsid] = XGlyphSet(gsid, src.formatId, src.glyphs)
                    }
                }
                null
            }
            19 -> { // RenderFreeGlyphSet
                if (body.size >= 4) {
                    val removed = glyphSets.remove(bb.int)
                    if (removed != null && glyphSets.values.none { it.glyphs === removed.glyphs }) {
                        removed.glyphs.clear()
                    }
                }
                null
            }
            20 -> { // RenderAddGlyphs
                handleAddGlyphs(bb)
                null
            }
            22 -> { // RenderFreeGlyphs
                if (body.size >= 4) {
                    val gsid = bb.int
                    val set = glyphSets[gsid]
                    if (set != null) {
                        while (bb.remaining() >= 4) {
                            set.glyphs.remove(bb.int)
                        }
                    }
                }
                null
            }
            23 -> { // RenderCompositeGlyphs8
                handleCompositeGlyphs(bb, elementBytes = 1)
                null
            }
            24 -> { // RenderCompositeGlyphs16
                handleCompositeGlyphs(bb, elementBytes = 2)
                null
            }
            25 -> { // RenderCompositeGlyphs32
                handleCompositeGlyphs(bb, elementBytes = 4)
                null
            }
            26 -> { // RenderFillRectangles
                handleFillRectangles(bb)
                null
            }
            28 -> { // RenderSetPictureTransform
                if (body.size >= 40) {
                    val pid = bb.int
                    val m00 = fixedToFloat(bb.int)
                    val m01 = fixedToFloat(bb.int)
                    val m02 = fixedToFloat(bb.int)
                    val m10 = fixedToFloat(bb.int)
                    val m11 = fixedToFloat(bb.int)
                    val m12 = fixedToFloat(bb.int)
                    val m20 = fixedToFloat(bb.int)
                    val m21 = fixedToFloat(bb.int)
                    val m22 = fixedToFloat(bb.int)
                    pictures[pid]?.let { pic ->
                        val isIdentity = m00 == 1f && m11 == 1f && m22 == 1f &&
                            m01 == 0f && m02 == 0f && m10 == 0f && m12 == 0f && m20 == 0f && m21 == 0f
                        pic.transformMatrix = if (isIdentity) {
                            null
                        } else {
                            Matrix().apply {
                                setValues(floatArrayOf(m00, m01, m02, m10, m11, m12, m20, m21, m22))
                            }
                        }
                    }
                }
                null
            }
            29 -> buildQueryFiltersReply(byteOrder, seq)
            30 -> { // RenderSetPictureFilter
                if (body.size >= 8) {
                    val pid = bb.int
                    val nbytes = bb.short.toInt() and 0xFFFF
                    bb.short // pad
                    if (nbytes > 0 && bb.remaining() >= nbytes) {
                        val nameBytes = ByteArray(nbytes)
                        bb.get(nameBytes)
                        pictures[pid]?.filterName = String(nameBytes, Charsets.ISO_8859_1)
                    }
                }
                null
            }
            33 -> { // RenderCreateSolidFill
                if (body.size >= 12) {
                    val pid = bb.int
                    val color = readPremulColor16ToArgb(bb)
                    pictures[pid] = XPicture(
                        id = pid,
                        kind = PictureKind.SOLID_FILL,
                        formatId = PICTFORMAT_ARGB32,
                        repeatMode = 1,
                        solidColor = color
                    )
                }
                null
            }
            34 -> { // RenderCreateLinearGradient
                if (body.size >= 24) {
                    val pid = bb.int
                    val x1 = fixedToFloat(bb.int)
                    val y1 = fixedToFloat(bb.int)
                    val x2 = fixedToFloat(bb.int)
                    val y2 = fixedToFloat(bb.int)
                    val numStops = bb.int.coerceIn(0, 64)
                    if (numStops >= 2 && bb.remaining() >= numStops * 12) {
                        val stops = FloatArray(numStops) { fixedToFloat(bb.int).coerceIn(0f, 1f) }
                        val colors = IntArray(numStops) { readPremulColor16ToArgb(bb) }
                        pictures[pid] = XPicture(
                            id = pid,
                            kind = PictureKind.LINEAR_GRADIENT,
                            formatId = PICTFORMAT_ARGB32,
                            linearStart = x1 to y1,
                            linearEnd = x2 to y2,
                            gradientStops = stops,
                            gradientColors = colors
                        )
                    }
                }
                null
            }
            35 -> { // RenderCreateRadialGradient
                if (body.size >= 32) {
                    val pid = bb.int
                    val ix = fixedToFloat(bb.int)
                    val iy = fixedToFloat(bb.int)
                    val ox = fixedToFloat(bb.int)
                    val oy = fixedToFloat(bb.int)
                    val ir = fixedToFloat(bb.int)
                    val or = fixedToFloat(bb.int).coerceAtLeast(1f)
                    val numStops = bb.int.coerceIn(0, 64)
                    if (numStops >= 2 && bb.remaining() >= numStops * 12) {
                        val stops = FloatArray(numStops) { fixedToFloat(bb.int).coerceIn(0f, 1f) }
                        val colors = IntArray(numStops) { readPremulColor16ToArgb(bb) }
                        pictures[pid] = XPicture(
                            id = pid,
                            kind = PictureKind.RADIAL_GRADIENT,
                            formatId = PICTFORMAT_ARGB32,
                            radialInner = Triple(ix, iy, ir),
                            radialOuter = Triple(ox, oy, or),
                            gradientStops = stops,
                            gradientColors = colors
                        )
                    }
                }
                null
            }
            // Void cursor/subpicture/tristrip helpers
            27, 31, 32, 36 -> null
            else -> null
        }
    }

    private fun applyPictureMask(pic: XPicture, mask: Int, bb: ByteBuffer) {
        for (bit in 0..12) {
            if ((mask and (1 shl bit)) == 0 || bb.remaining() < 4) continue
            val v = bb.int
            when (bit) {
                0 -> pic.repeatMode = v and 0xFF // CPRepeat (CARD8)
                1 -> pic.alphaMap = v   // CPAlphaMap
                4 -> pic.clipOriginX = v // CPClipXOrigin
                5 -> pic.clipOriginY = v // CPClipYOrigin
                6 -> if (v == 0) pic.clipRects = null // CPClipMask = None
            }
        }
    }

    private fun handleFillRectangles(bb: ByteBuffer) {
        if (bb.remaining() < 16) return
        val op = bb.get().toInt() and 0xFF
        bb.get(); bb.get(); bb.get() // pad
        val dstId = bb.int
        val color = readPremulColor16ToArgb(bb)
        val dstPic = pictures[dstId] ?: return
        if (dstPic.kind != PictureKind.DRAWABLE) return

        val rects = ArrayList<Rect>()
        while (bb.remaining() >= 8) {
            val rx = bb.short.toInt()
            val ry = bb.short.toInt()
            val rw = bb.short.toInt() and 0xFFFF
            val rh = bb.short.toInt() and 0xFFFF
            if (rw > 0 && rh > 0) rects.add(Rect(rx, ry, rx + rw, ry + rh))
        }
        if (rects.isEmpty()) return

        renderOpsCounter.incrementAndGet()
        val effectiveColor = normalizeColorForTarget(color, dstPic)
        val paint = scratchPaint.get()!!.apply {
            reset()
            style = Paint.Style.FILL
            this.color = effectiveColor
            xfermode = cachedXfermode(renderOpToPorterDuff(op))
        }
        drawToDrawable(dstPic.drawableId) { canvas ->
            val saveCount = applyPictureClip(canvas, dstPic)
            try {
                for (r in rects) {
                    canvas.drawRect(r, paint)
                }
            } finally {
                canvas.restoreToCount(saveCount)
            }
        }
    }

    private fun handleComposite(bb: ByteBuffer) {
        if (bb.remaining() < 32) return
        val op = bb.get().toInt() and 0xFF
        bb.get(); bb.get(); bb.get()
        val srcId = bb.int
        val maskId = bb.int
        val dstId = bb.int
        val srcX = bb.short.toInt()
        val srcY = bb.short.toInt()
        val maskX = bb.short.toInt()
        val maskY = bb.short.toInt()
        val dstX = bb.short.toInt()
        val dstY = bb.short.toInt()
        val w = bb.short.toInt() and 0xFFFF
        val h = bb.short.toInt() and 0xFFFF
        if (w <= 0 || h <= 0) return

        val srcPic = pictures[srcId] ?: return
        val dstPic = pictures[dstId] ?: return
        if (dstPic.kind != PictureKind.DRAWABLE) return
        val maskPic = if (maskId != 0) pictures[maskId] else null

        renderOpsCounter.incrementAndGet()
        val porterDuff = renderOpToPorterDuff(op)
        val xfer = cachedXfermode(porterDuff)

        // Fast path: Solid fill without mask
        if (maskPic == null && srcPic.kind == PictureKind.SOLID_FILL) {
            val effectiveColor = normalizeColorForTarget(srcPic.solidColor, dstPic)
            val paint = scratchPaint.get()!!.apply {
                reset()
                style = Paint.Style.FILL
                color = effectiveColor
                xfermode = xfer
            }
            drawToDrawable(dstPic.drawableId) { canvas ->
                val save = applyPictureClip(canvas, dstPic)
                try {
                    canvas.drawRect(dstX.toFloat(), dstY.toFloat(), (dstX + w).toFloat(), (dstY + h).toFloat(), paint)
                } finally {
                    canvas.restoreToCount(save)
                }
            }
            return
        }

        // Fast path: Solid source + Mask picture (very common in GTK3 icons, rounded corners & text shadows)
        if (maskPic != null && srcPic.kind == PictureKind.SOLID_FILL) {
            val effectiveSolid = normalizeColorForTarget(srcPic.solidColor, dstPic)
            if (maskPic.kind == PictureKind.SOLID_FILL) {
                val maskAlpha = Color.alpha(maskPic.solidColor)
                val srcAlpha = (Color.alpha(effectiveSolid) * maskAlpha) / 255
                val modulated = Color.argb(srcAlpha, Color.red(effectiveSolid), Color.green(effectiveSolid), Color.blue(effectiveSolid))
                val paint = scratchPaint.get()!!.apply {
                    reset()
                    style = Paint.Style.FILL
                    color = modulated
                    xfermode = xfer
                }
                drawToDrawable(dstPic.drawableId) { canvas ->
                    val save = applyPictureClip(canvas, dstPic)
                    try {
                        canvas.drawRect(dstX.toFloat(), dstY.toFloat(), (dstX + w).toFloat(), (dstY + h).toFloat(), paint)
                    } finally {
                        canvas.restoreToCount(save)
                    }
                }
                return
            }
            val maskBmp = resolvePictureBitmap(maskPic)
            if (maskBmp != null && !maskBmp.isRecycled) {
                val paint = scratchPaint.get()!!.apply {
                    reset()
                    isFilterBitmap = true
                    colorFilter = PorterDuffColorFilter(effectiveSolid, PorterDuff.Mode.SRC_IN)
                    xfermode = xfer
                }
                drawToDrawable(dstPic.drawableId) { canvas ->
                    if (!maskBmp.isRecycled) {
                        val save = applyPictureClip(canvas, dstPic)
                        try {
                            canvas.clipRect(dstX, dstY, dstX + w, dstY + h)
                            drawSourceBitmapWithRepeat(
                                canvas = canvas,
                                srcPic = maskPic,
                                srcBmp = maskBmp,
                                srcX = maskX,
                                srcY = maskY,
                                dstX = dstX,
                                dstY = dstY,
                                w = w,
                                h = h,
                                paint = paint,
                                isSrcCopyOp = false,
                                isOpaqueDst = isOpaqueTargetPicture(dstPic)
                            )
                        } finally {
                            canvas.restoreToCount(save)
                        }
                    }
                }
                return
            }
        }

        // Gradient source without mask
        if (maskPic == null && (srcPic.kind == PictureKind.LINEAR_GRADIENT || srcPic.kind == PictureKind.RADIAL_GRADIENT)) {
            val shader = buildGradientShader(srcPic, (dstX - srcX).toFloat(), (dstY - srcY).toFloat()) ?: return
            val paint = scratchPaint.get()!!.apply {
                reset()
                isAntiAlias = true
                this.shader = shader
                style = Paint.Style.FILL
                xfermode = xfer
            }
            drawToDrawable(dstPic.drawableId) { canvas ->
                val save = applyPictureClip(canvas, dstPic)
                try {
                    canvas.drawRect(dstX.toFloat(), dstY.toFloat(), (dstX + w).toFloat(), (dstY + h).toFloat(), paint)
                } finally {
                    canvas.restoreToCount(save)
                }
            }
            return
        }

        // Drawable source -> Drawable destination (with optional repeat tiling, filter, and optional mask)
        if (srcPic.kind == PictureKind.DRAWABLE) {
            val srcBmp = resolvePictureBitmap(srcPic) ?: return
            if (srcBmp.isRecycled) return
            val maskBmp = maskPic?.let { resolvePictureBitmap(it) }
            val maskSolidAlpha = if (maskPic?.kind == PictureKind.SOLID_FILL) Color.alpha(maskPic.solidColor) else 255
            val srcIsOpaqueRgb24 = srcPic.formatId == PICTFORMAT_RGB24 || isOpaqueDrawable(srcPic.drawableId)
            val forceDstOpaque = maskBmp == null && maskSolidAlpha == 255 &&
                (srcIsOpaqueRgb24 || (porterDuff == PorterDuff.Mode.SRC && isOpaqueTargetPicture(dstPic)))
            val paint = scratchPaint.get()!!.apply {
                reset()
                isFilterBitmap = srcPic.filterName != "nearest"
                alpha = maskSolidAlpha
                if (forceDstOpaque) {
                    colorFilter = OPAQUE_ALPHA_COLOR_FILTER
                }
                xfermode = xfer
            }
            drawToDrawable(dstPic.drawableId) { canvas ->
                if (srcBmp.isRecycled) return@drawToDrawable
                val save = applyPictureClip(canvas, dstPic)
                try {
                    canvas.clipRect(dstX, dstY, dstX + w, dstY + h)
                    val isSrcCopyOp = porterDuff == PorterDuff.Mode.SRC
                    val isOpaqueDst = isOpaqueTargetPicture(dstPic)
                    if (maskBmp != null && !maskBmp.isRecycled) {
                        val layerRect = scratchLayerRectF.get()!!.apply {
                            set(dstX.toFloat(), dstY.toFloat(), (dstX + w).toFloat(), (dstY + h).toFloat())
                        }
                        val layerSave = canvas.saveLayer(layerRect, paint)
                        try {
                            val drawPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
                                isFilterBitmap = srcPic.filterName != "nearest"
                                if (srcIsOpaqueRgb24) colorFilter = OPAQUE_ALPHA_COLOR_FILTER
                            }
                            drawSourceBitmapWithRepeat(
                                canvas = canvas,
                                srcPic = srcPic,
                                srcBmp = srcBmp,
                                srcX = srcX,
                                srcY = srcY,
                                dstX = dstX,
                                dstY = dstY,
                                w = w,
                                h = h,
                                paint = drawPaint,
                                isSrcCopyOp = false,
                                isOpaqueDst = false
                            )
                            val maskPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
                                isFilterBitmap = maskPic?.filterName != "nearest"
                                xfermode = cachedXfermode(PorterDuff.Mode.DST_IN)
                            }
                            drawSourceBitmapWithRepeat(
                                canvas = canvas,
                                srcPic = maskPic!!,
                                srcBmp = maskBmp,
                                srcX = maskX,
                                srcY = maskY,
                                dstX = dstX,
                                dstY = dstY,
                                w = w,
                                h = h,
                                paint = maskPaint,
                                isSrcCopyOp = false,
                                isOpaqueDst = false
                            )
                        } finally {
                            canvas.restoreToCount(layerSave)
                        }
                    } else {
                        drawSourceBitmapWithRepeat(
                            canvas = canvas,
                            srcPic = srcPic,
                            srcBmp = srcBmp,
                            srcX = srcX,
                            srcY = srcY,
                            dstX = dstX,
                            dstY = dstY,
                            w = w,
                            h = h,
                            paint = paint,
                            isSrcCopyOp = isSrcCopyOp,
                            isOpaqueDst = isOpaqueDst
                        )
                    }
                } finally {
                    canvas.restoreToCount(save)
                }
            }
        }
    }

    private fun drawSourceBitmapWithRepeat(
        canvas: Canvas,
        srcPic: XPicture,
        srcBmp: Bitmap,
        srcX: Int,
        srcY: Int,
        dstX: Int,
        dstY: Int,
        w: Int,
        h: Int,
        paint: Paint,
        isSrcCopyOp: Boolean = false,
        isOpaqueDst: Boolean = false
    ) {
        if (srcPic.repeatMode != 0) {
            val tileMode = when (srcPic.repeatMode) {
                2 -> Shader.TileMode.CLAMP
                3 -> Shader.TileMode.MIRROR
                else -> Shader.TileMode.REPEAT
            }
            val shader = BitmapShader(srcBmp, tileMode, tileMode)
            val m = Matrix()
            srcPic.transformMatrix?.let { inv ->
                val fwd = Matrix()
                if (inv.invert(fwd)) m.set(fwd)
            }
            m.postTranslate((dstX - srcX).toFloat(), (dstY - srcY).toFloat())
            shader.setLocalMatrix(m)
            val tiledPaint = Paint(paint).apply {
                this.shader = shader
                style = Paint.Style.FILL
            }
            canvas.drawRect(dstX.toFloat(), dstY.toFloat(), (dstX + w).toFloat(), (dstY + h).toFloat(), tiledPaint)
        } else {
            val transform = srcPic.transformMatrix
            if (transform != null) {
                // XRender RepeatNone with PictureTransform (used by Cairo/GTK3 for icons, images, and wallpapers):
                // transform maps (dst - (dstX - srcX)) -> src, so fwd = transform^-1 followed by postTranslate(dstX - srcX)
                // maps source bitmap coordinates directly onto canvas coordinates while RepeatNone clips cleanly to srcBmp.
                val fwd = Matrix()
                if (transform.invert(fwd)) {
                    fwd.postTranslate((dstX - srcX).toFloat(), (dstY - srcY).toFloat())
                    if (isSrcCopyOp) {
                        val clearPaint = Paint().apply {
                            color = if (isOpaqueDst) Color.BLACK else Color.TRANSPARENT
                            style = Paint.Style.FILL
                            xfermode = cachedXfermode(PorterDuff.Mode.SRC)
                        }
                        canvas.drawRect(dstX.toFloat(), dstY.toFloat(), (dstX + w).toFloat(), (dstY + h).toFloat(), clearPaint)
                    }
                    canvas.drawBitmap(srcBmp, fwd, paint)
                }
            } else {
                // Canvas is already clipped to [dstX, dstX+w) x [dstY, dstY+h); drawing at (dstX - srcX, dstY - srcY)
                // preserves exact 1:1 pixel alignment even when srcX/srcY are negative or exceed srcBmp bounds.
                if (isSrcCopyOp && (srcX < 0 || srcY < 0 || srcX + w > srcBmp.width || srcY + h > srcBmp.height)) {
                    val clearPaint = Paint().apply {
                        color = if (isOpaqueDst) Color.BLACK else Color.TRANSPARENT
                        style = Paint.Style.FILL
                        xfermode = cachedXfermode(PorterDuff.Mode.SRC)
                    }
                    canvas.drawRect(dstX.toFloat(), dstY.toFloat(), (dstX + w).toFloat(), (dstY + h).toFloat(), clearPaint)
                }
                canvas.drawBitmap(srcBmp, (dstX - srcX).toFloat(), (dstY - srcY).toFloat(), paint)
            }
        }
    }

    private fun handleTrapezoids(bb: ByteBuffer) {
        if (bb.remaining() < 20) return
        val op = bb.get().toInt() and 0xFF
        bb.get(); bb.get(); bb.get()
        val srcId = bb.int
        val dstId = bb.int
        bb.int // maskFormat
        val srcX = bb.short.toInt()
        val srcY = bb.short.toInt()
        val srcPic = pictures[srcId] ?: return
        val dstPic = pictures[dstId] ?: return
        if (dstPic.kind != PictureKind.DRAWABLE) return

        val path = Path()
        var count = 0
        var firstLeft = 0f
        var firstTop = 0f
        while (bb.remaining() >= 40) {
            val top = fixedToFloat(bb.int)
            val bottom = fixedToFloat(bb.int)
            val lx1 = fixedToFloat(bb.int); val ly1 = fixedToFloat(bb.int)
            val lx2 = fixedToFloat(bb.int); val ly2 = fixedToFloat(bb.int)
            val rx1 = fixedToFloat(bb.int); val ry1 = fixedToFloat(bb.int)
            val rx2 = fixedToFloat(bb.int); val ry2 = fixedToFloat(bb.int)
            val ltX = interpolateX(lx1, ly1, lx2, ly2, top)
            val lbX = interpolateX(lx1, ly1, lx2, ly2, bottom)
            val rtX = interpolateX(rx1, ry1, rx2, ry2, top)
            val rbX = interpolateX(rx1, ry1, rx2, ry2, bottom)
            if (count == 0) {
                firstLeft = minOf(ltX, lbX)
                firstTop = top
            }
            path.moveTo(ltX, top)
            path.lineTo(rtX, top)
            path.lineTo(rbX, bottom)
            path.lineTo(lbX, bottom)
            path.close()
            count++
        }
        if (count == 0) return

        renderOpsCounter.incrementAndGet()
        val paint = buildSourcePaint(srcPic, op, firstLeft - srcX, firstTop - srcY, dstPic) ?: return
        paint.isAntiAlias = true
        drawToDrawable(dstPic.drawableId) { canvas ->
            val save = applyPictureClip(canvas, dstPic)
            try {
                canvas.drawPath(path, paint)
            } finally {
                canvas.restoreToCount(save)
            }
        }
    }

    private fun handleTriangles(bb: ByteBuffer) {
        if (bb.remaining() < 20) return
        val op = bb.get().toInt() and 0xFF
        bb.get(); bb.get(); bb.get()
        val srcId = bb.int
        val dstId = bb.int
        bb.int // maskFormat
        val srcX = bb.short.toInt()
        val srcY = bb.short.toInt()
        val srcPic = pictures[srcId] ?: return
        val dstPic = pictures[dstId] ?: return
        if (dstPic.kind != PictureKind.DRAWABLE) return

        val path = Path()
        var count = 0
        var firstX = 0f
        var firstY = 0f
        while (bb.remaining() >= 24) {
            val x1 = fixedToFloat(bb.int); val y1 = fixedToFloat(bb.int)
            val x2 = fixedToFloat(bb.int); val y2 = fixedToFloat(bb.int)
            val x3 = fixedToFloat(bb.int); val y3 = fixedToFloat(bb.int)
            if (count == 0) {
                firstX = x1
                firstY = y1
            }
            path.moveTo(x1, y1)
            path.lineTo(x2, y2)
            path.lineTo(x3, y3)
            path.close()
            count++
        }
        if (count == 0) return

        renderOpsCounter.incrementAndGet()
        val paint = buildSourcePaint(srcPic, op, firstX - srcX, firstY - srcY, dstPic) ?: return
        paint.isAntiAlias = true
        drawToDrawable(dstPic.drawableId) { canvas ->
            val save = applyPictureClip(canvas, dstPic)
            try {
                canvas.drawPath(path, paint)
            } finally {
                canvas.restoreToCount(save)
            }
        }
    }

    private fun handleAddGlyphs(bb: ByteBuffer) {
        if (bb.remaining() < 8) return
        val gsid = bb.int
        val numGlyphs = bb.int.coerceIn(0, 4096)
        val set = glyphSets[gsid] ?: return
        if (bb.remaining() < numGlyphs * 16) return

        val ids = IntArray(numGlyphs) { bb.int }
        data class GlyphHeader(val w: Int, val h: Int, val x: Int, val y: Int, val xOff: Int, val yOff: Int)
        val headers = Array(numGlyphs) {
            GlyphHeader(
                w = bb.short.toInt() and 0xFFFF,
                h = bb.short.toInt() and 0xFFFF,
                x = bb.short.toInt(),
                y = bb.short.toInt(),
                xOff = bb.short.toInt(),
                yOff = bb.short.toInt()
            )
        }

        for (i in 0 until numGlyphs) {
            val h = headers[i]
            val bmp = decodeGlyphBitmap(set.formatId, h.w, h.h, bb)
            set.glyphs[ids[i]] = XGlyph(ids[i], h.w, h.h, h.x, h.y, h.xOff, h.yOff, bmp)
        }
    }

    private fun decodeGlyphBitmap(formatId: Int, w: Int, h: Int, bb: ByteBuffer): Bitmap? {
        if (w <= 0 || h <= 0) return null
        return when (formatId) {
            PICTFORMAT_A8 -> {
                val stride = (w + 3) and 3.inv()
                val totalBytes = stride * h
                if (bb.remaining() < totalBytes) return null
                val pixels = IntArray(w * h)
                val row = ByteArray(stride)
                for (y in 0 until h) {
                    bb.get(row)
                    val rowOff = y * w
                    for (x in 0 until w) {
                        val a = row[x].toInt() and 0xFF
                        pixels[rowOff + x] = (a shl 24) or 0x00FFFFFF
                    }
                }
                runCatching { Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888) }.getOrNull()
            }
            PICTFORMAT_A1 -> {
                val stride = (((w + 31) / 32) * 4)
                val totalBytes = stride * h
                if (bb.remaining() < totalBytes) return null
                val pixels = IntArray(w * h)
                val row = ByteArray(stride)
                for (y in 0 until h) {
                    bb.get(row)
                    val rowOff = y * w
                    for (x in 0 until w) {
                        val bit = (row[x ushr 3].toInt() ushr (x and 7)) and 1
                        pixels[rowOff + x] = if (bit != 0) Color.WHITE else Color.TRANSPARENT
                    }
                }
                runCatching { Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888) }.getOrNull()
            }
            else -> { // ARGB32 / RGB24 (premultiplied BGRA little-endian)
                val totalBytes = w * h * 4
                if (bb.remaining() < totalBytes) return null
                val pixels = IntArray(w * h)
                val raw = ByteArray(totalBytes)
                bb.get(raw)
                var idx = 0
                for (p in 0 until w * h) {
                    val b = raw[idx].toInt() and 0xFF
                    val g = raw[idx + 1].toInt() and 0xFF
                    val r = raw[idx + 2].toInt() and 0xFF
                    val a = if (formatId == PICTFORMAT_RGB24) 255 else (raw[idx + 3].toInt() and 0xFF)
                    pixels[p] = unpremultiplyBgraToStraightArgb(b, g, r, a)
                    idx += 4
                }
                runCatching { Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888) }.getOrNull()
            }
        }
    }

    private fun handleCompositeGlyphs(bb: ByteBuffer, elementBytes: Int) {
        if (bb.remaining() < 24) return
        val op = bb.get().toInt() and 0xFF
        bb.get(); bb.get(); bb.get()
        val srcId = bb.int
        val dstId = bb.int
        bb.int // maskFormat
        var currentGsId = bb.int
        val srcX = bb.short.toInt()
        val srcY = bb.short.toInt()

        val srcPic = pictures[srcId] ?: return
        val dstPic = pictures[dstId] ?: return
        if (dstPic.kind != PictureKind.DRAWABLE) return

        val srcColor = when (srcPic.kind) {
            PictureKind.SOLID_FILL -> normalizeColorForTarget(srcPic.solidColor, dstPic)
            PictureKind.DRAWABLE -> {
                // Cairo/GTK3/Xft commonly passes a 1x1 repeated Pixmap picture as the text foreground color
                val srcBmp = resolvePictureBitmap(srcPic)
                val sampled = if (srcBmp != null && srcBmp.width > 0 && srcBmp.height > 0) {
                    val sx = if (srcBmp.width == 1) 0 else srcX.coerceIn(0, srcBmp.width - 1)
                    val sy = if (srcBmp.height == 1) 0 else srcY.coerceIn(0, srcBmp.height - 1)
                    runCatching { srcBmp.getPixel(sx, sy) }.getOrDefault(Color.WHITE)
                } else {
                    Color.WHITE
                }
                if (srcPic.formatId == PICTFORMAT_RGB24 || isOpaqueDrawable(srcPic.drawableId)) {
                    sampled or (0xFF shl 24)
                } else {
                    sampled
                }
            }
            PictureKind.LINEAR_GRADIENT, PictureKind.RADIAL_GRADIENT ->
                srcPic.gradientColors?.firstOrNull() ?: Color.WHITE
        }
        val pdMode = renderOpToPorterDuff(op)
        val tintedPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = PorterDuffColorFilter(srcColor, PorterDuff.Mode.SRC_IN)
            xfermode = PorterDuffXfermode(pdMode)
        }
        val colorGlyphPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
            xfermode = PorterDuffXfermode(pdMode)
        }

        // Parse glyph elements ahead of acquiring fbLock
        data class DrawableGlyph(val bmp: Bitmap, val x: Int, val y: Int, val isColorGlyph: Boolean)
        val drawList = ArrayList<DrawableGlyph>()
        var curX = 0
        var curY = 0

        while (bb.remaining() >= 8) {
            val len = bb.get().toInt() and 0xFF
            bb.get(); bb.get(); bb.get() // pad
            val deltaX = bb.short.toInt()
            val deltaY = bb.short.toInt()
            curX += deltaX
            curY += deltaY
            if (len == 255) {
                // Switch glyphset
                if (bb.remaining() >= 4) {
                    currentGsId = bb.int
                } else {
                    break
                }
            } else {
                val byteCount = len * elementBytes
                val pad = (4 - (byteCount and 3)) and 3
                if (bb.remaining() < byteCount) break
                val set = glyphSets[currentGsId]
                val isColorSet = set?.formatId == PICTFORMAT_ARGB32 || set?.formatId == PICTFORMAT_RGB24
                for (i in 0 until len) {
                    val gid = when (elementBytes) {
                        1 -> bb.get().toInt() and 0xFF
                        2 -> bb.short.toInt() and 0xFFFF
                        else -> bb.int
                    }
                    val g = set?.glyphs?.get(gid)
                    if (g != null) {
                        val bmp = g.bitmap
                        if (bmp != null && !bmp.isRecycled) {
                            drawList.add(DrawableGlyph(bmp, curX - g.xOrigin, curY - g.yOrigin, isColorSet))
                        }
                        curX += g.xOff
                        curY += g.yOff
                    }
                }
                if (pad > 0 && bb.remaining() >= pad) {
                    bb.position(bb.position() + pad)
                }
            }
        }

        if (drawList.isEmpty()) return
        renderOpsCounter.incrementAndGet()
        drawToDrawable(dstPic.drawableId) { canvas ->
            val save = applyPictureClip(canvas, dstPic)
            try {
                for (dg in drawList) {
                    if (!dg.bmp.isRecycled) {
                        canvas.drawBitmap(
                            dg.bmp,
                            dg.x.toFloat(),
                            dg.y.toFloat(),
                            if (dg.isColorGlyph) colorGlyphPaint else tintedPaint
                        )
                    }
                }
            } finally {
                canvas.restoreToCount(save)
            }
        }
    }

    private fun isOpaqueTargetPicture(pic: XPicture): Boolean =
        pic.formatId == PICTFORMAT_RGB24 || (pic.kind == PictureKind.DRAWABLE && isOpaqueDrawable(pic.drawableId))

    private fun normalizeColorForTarget(color: Int, dstPic: XPicture): Int =
        if (isOpaqueTargetPicture(dstPic)) (color or (0xFF shl 24)) else color

    private fun buildSourcePaint(srcPic: XPicture, op: Int, offX: Float, offY: Float, dstPic: XPicture? = null): Paint? {
        val pd = renderOpToPorterDuff(op)
        return when (srcPic.kind) {
            PictureKind.SOLID_FILL -> Paint().apply {
                style = Paint.Style.FILL
                color = if (dstPic != null) normalizeColorForTarget(srcPic.solidColor, dstPic) else srcPic.solidColor
                xfermode = PorterDuffXfermode(pd)
            }
            PictureKind.LINEAR_GRADIENT, PictureKind.RADIAL_GRADIENT -> {
                val shader = buildGradientShader(srcPic, offX, offY) ?: return null
                Paint().apply {
                    style = Paint.Style.FILL
                    this.shader = shader
                    xfermode = PorterDuffXfermode(pd)
                }
            }
            PictureKind.DRAWABLE -> {
                val bmp = resolvePictureBitmap(srcPic) ?: return null
                val tileMode = when (srcPic.repeatMode) {
                    1 -> Shader.TileMode.REPEAT
                    3 -> Shader.TileMode.MIRROR
                    else -> Shader.TileMode.CLAMP
                }
                val shader = BitmapShader(bmp, tileMode, tileMode)
                val m = Matrix()
                srcPic.transformMatrix?.let { inv ->
                    val fwd = Matrix()
                    if (inv.invert(fwd)) m.set(fwd)
                }
                if (offX != 0f || offY != 0f) {
                    m.postTranslate(offX, offY)
                }
                if (!m.isIdentity) {
                    shader.setLocalMatrix(m)
                }
                Paint(Paint.FILTER_BITMAP_FLAG).apply {
                    style = Paint.Style.FILL
                    this.shader = shader
                    if (srcPic.formatId == PICTFORMAT_RGB24 || isOpaqueDrawable(srcPic.drawableId)) {
                        colorFilter = OPAQUE_ALPHA_COLOR_FILTER
                    }
                    xfermode = PorterDuffXfermode(pd)
                }
            }
        }
    }

    private fun buildGradientShader(pic: XPicture, offsetX: Float, offsetY: Float): Shader? {
        val colors = pic.gradientColors ?: return null
        val stops = pic.gradientStops ?: return null
        if (colors.size < 2 || stops.size != colors.size) return null
        val tileMode = when (pic.repeatMode) {
            1 -> Shader.TileMode.REPEAT
            3 -> Shader.TileMode.MIRROR
            else -> Shader.TileMode.CLAMP
        }
        val shader = when (pic.kind) {
            PictureKind.LINEAR_GRADIENT -> {
                val s = pic.linearStart ?: return null
                val e = pic.linearEnd ?: return null
                LinearGradient(s.first, s.second, e.first, e.second, colors, stops, tileMode)
            }
            PictureKind.RADIAL_GRADIENT -> {
                val outer = pic.radialOuter ?: return null
                RadialGradient(outer.first, outer.second, outer.third.coerceAtLeast(1f), colors, stops, tileMode)
            }
            else -> return null
        }
        val m = Matrix()
        pic.transformMatrix?.let { inv ->
            val fwd = Matrix()
            if (inv.invert(fwd)) m.set(fwd)
        }
        if (offsetX != 0f || offsetY != 0f) {
            m.postTranslate(offsetX, offsetY)
        }
        if (!m.isIdentity) {
            shader.setLocalMatrix(m)
        }
        return shader
    }

    private fun applyPictureClip(canvas: Canvas, pic: XPicture): Int {
        val save = canvas.save()
        val rects = pic.clipRects
        if (!rects.isNullOrEmpty()) {
            // Union bounding rect for fast hardware clip (or exact rect if 1 rect)
            if (rects.size == 1) {
                val r = rects[0]
                canvas.clipRect(
                    r.left + pic.clipOriginX,
                    r.top + pic.clipOriginY,
                    r.right + pic.clipOriginX,
                    r.bottom + pic.clipOriginY
                )
            } else {
                val clipPath = Path()
                for (r in rects) {
                    clipPath.addRect(
                        (r.left + pic.clipOriginX).toFloat(),
                        (r.top + pic.clipOriginY).toFloat(),
                        (r.right + pic.clipOriginX).toFloat(),
                        (r.bottom + pic.clipOriginY).toFloat(),
                        Path.Direction.CW
                    )
                }
                canvas.clipPath(clipPath)
            }
        }
        return save
    }

    private fun buildQueryVersionReply(order: ByteOrder, seq: Int): ByteArray {
        val bb = allocateReply(order, 32, seq)
        bb.putInt(8, 0)  // major = 0
        bb.putInt(12, 11) // minor = 11
        return bb.array()
    }

    private fun buildEmptyPictIndexValuesReply(order: ByteOrder, seq: Int): ByteArray {
        val bb = allocateReply(order, 32, seq)
        bb.putInt(8, 0) // num_values = 0
        return bb.array()
    }

    private fun buildQueryFiltersReply(order: ByteOrder, seq: Int): ByteArray {
        val filters = listOf("nearest", "bilinear")
        val namesOut = ByteArrayOutputStream()
        for (f in filters) {
            val b = f.toByteArray(Charsets.ISO_8859_1)
            namesOut.write(b.size)
            namesOut.write(b)
        }
        val namesRaw = namesOut.toByteArray()
        val padded = namesRaw.size + ((4 - (namesRaw.size and 3)) and 3)
        val bb = allocateReply(order, 32 + padded, seq)
        bb.putInt(8, 0) // num_aliases
        bb.putInt(12, filters.size) // num_filters
        bb.position(32)
        bb.put(namesRaw)
        return bb.array()
    }

    private fun buildQueryPictFormatsReply(order: ByteOrder, seq: Int): ByteArray {
        // 4 PictFormInfo (28 bytes each = 112 bytes)
        // + 1 PictScreen (8 bytes)
        //   + 4 PictDepth entries: depth 1 (8B, 0 visuals), depth 8 (8B, 0 visuals),
        //     depth 24 (8B + 1 PictVisual 8B = 16B), depth 32 (8B + 1 PictVisual 8B = 16B) = 48 bytes
        // + 1 Subpixel order (4 bytes)
        // Total payload = 112 + 8 + 48 + 4 = 172 bytes
        val payload = ByteArrayOutputStream()

        fun writeDirectFormat(id: Int, depth: Int, rShift: Int, rMask: Int, gShift: Int, gMask: Int, bShift: Int, bMask: Int, aShift: Int, aMask: Int) {
            val f = ByteBuffer.allocate(28).order(order)
            f.putInt(id)
            f.put(1) // type = Direct (1)
            f.put(depth.toByte())
            f.putShort(0) // pad
            f.putShort(rShift.toShort()); f.putShort(rMask.toShort())
            f.putShort(gShift.toShort()); f.putShort(gMask.toShort())
            f.putShort(bShift.toShort()); f.putShort(bMask.toShort())
            f.putShort(aShift.toShort()); f.putShort(aMask.toShort())
            f.putInt(0) // colormap = None
            payload.write(f.array())
        }

        writeDirectFormat(PICTFORMAT_ARGB32, 32, 16, 0xFF, 8, 0xFF, 0, 0xFF, 24, 0xFF)
        writeDirectFormat(PICTFORMAT_RGB24, 24, 16, 0xFF, 8, 0xFF, 0, 0xFF, 0, 0)
        writeDirectFormat(PICTFORMAT_A8, 8, 0, 0, 0, 0, 0, 0, 0, 0xFF)
        writeDirectFormat(PICTFORMAT_A1, 1, 0, 0, 0, 0, 0, 0, 0, 0x01)

        // PictScreen (num_depths = 4, fallback = PICTFORMAT_RGB24)
        val scr = ByteBuffer.allocate(8).order(order)
        scr.putInt(4)
        scr.putInt(PICTFORMAT_RGB24)
        payload.write(scr.array())

        fun writePictDepth(depth: Int, visuals: List<Pair<Int, Int>>) {
            val d = ByteBuffer.allocate(8 + visuals.size * 8).order(order)
            d.put(depth.toByte())
            d.put(0)
            d.putShort(visuals.size.toShort())
            d.putInt(0)
            for ((vid, fid) in visuals) {
                d.putInt(vid)
                d.putInt(fid)
            }
            payload.write(d.array())
        }

        writePictDepth(1, emptyList())
        writePictDepth(8, emptyList())
        writePictDepth(24, listOf(trueColorVisualId to PICTFORMAT_RGB24))
        writePictDepth(32, listOf(argbVisualId to PICTFORMAT_ARGB32))

        // Subpixel order for screen 0 = SubPixelHorizontalRGB (1)
        val sub = ByteBuffer.allocate(4).order(order)
        sub.putInt(1)
        payload.write(sub.array())

        val raw = payload.toByteArray()
        val reply = allocateReply(order, 32 + raw.size, seq)
        reply.putInt(8, 4)  // num_formats
        reply.putInt(12, 1) // num_screens
        reply.putInt(16, 4) // num_depths
        reply.putInt(20, 2) // num_visuals
        reply.putInt(24, 1) // num_subpixel
        reply.position(32)
        reply.put(raw)
        return reply.array()
    }

    private fun allocateReply(order: ByteOrder, totalBytes: Int, seq: Int): ByteBuffer {
        val aligned = ((totalBytes.coerceAtLeast(32) + 3) / 4) * 4
        val bb = ByteBuffer.allocate(aligned).order(order)
        bb.put(0, 1)
        bb.put(1, 0)
        bb.putShort(2, (seq and 0xFFFF).toShort())
        bb.putInt(4, (aligned - 32) / 4)
        return bb
    }

    companion object {
        const val PICTFORMAT_ARGB32 = 0x00000101
        const val PICTFORMAT_RGB24 = 0x00000102
        const val PICTFORMAT_A8 = 0x00000103
        const val PICTFORMAT_A1 = 0x00000104

        /** Forces alpha=255 in Skia/HWUI when drawing RGB24 (depth-24) sources onto ARGB_8888 bitmaps. */
        val OPAQUE_ALPHA_COLOR_FILTER = ColorMatrixColorFilter(
            floatArrayOf(
                1f, 0f, 0f, 0f, 0f,
                0f, 1f, 0f, 0f, 0f,
                0f, 0f, 1f, 0f, 0f,
                0f, 0f, 0f, 0f, 255f
            )
        )

        fun fixedToFloat(fixed: Int): Float = fixed / 65536f

        fun interpolateX(x1: Float, y1: Float, x2: Float, y2: Float, y: Float): Float {
            val dy = y2 - y1
            if (kotlin.math.abs(dy) < 0.0001f) return x1
            return x1 + ((y - y1) / dy) * (x2 - x1)
        }

        /**
         * Converts an XRender 16-bit premultiplied RGBA color (8 bytes in [bb]) into a
         * straight (non-premultiplied) Android ARGB `Color` int.
         */
        fun readPremulColor16ToArgb(bb: ByteBuffer): Int {
            val r16 = bb.short.toInt() and 0xFFFF
            val g16 = bb.short.toInt() and 0xFFFF
            val b16 = bb.short.toInt() and 0xFFFF
            val a16 = bb.short.toInt() and 0xFFFF
            val a = (a16 ushr 8).coerceIn(0, 255)
            val rPre = (r16 ushr 8).coerceIn(0, 255)
            val gPre = (g16 ushr 8).coerceIn(0, 255)
            val bPre = (b16 ushr 8).coerceIn(0, 255)
            return unpremultiplyBgraToStraightArgb(bPre, gPre, rPre, a)
        }

        fun unpremultiplyBgraToStraightArgb(bPre: Int, gPre: Int, rPre: Int, a: Int): Int {
            if (a <= 0) return 0
            if (a >= 255) return (0xFF shl 24) or (rPre shl 16) or (gPre shl 8) or bPre
            val r = ((rPre * 255 + (a ushr 1)) / a).coerceIn(0, 255)
            val g = ((gPre * 255 + (a ushr 1)) / a).coerceIn(0, 255)
            val b = ((bPre * 255 + (a ushr 1)) / a).coerceIn(0, 255)
            return (a shl 24) or (r shl 16) or (g shl 8) or b
        }

        fun renderOpToPorterDuff(op: Int): PorterDuff.Mode = when (op) {
            0 -> PorterDuff.Mode.CLEAR
            1 -> PorterDuff.Mode.SRC
            2 -> PorterDuff.Mode.DST
            3 -> PorterDuff.Mode.SRC_OVER
            4 -> PorterDuff.Mode.DST_OVER
            5 -> PorterDuff.Mode.SRC_IN
            6 -> PorterDuff.Mode.DST_IN
            7 -> PorterDuff.Mode.SRC_OUT
            8 -> PorterDuff.Mode.DST_OUT
            9 -> PorterDuff.Mode.SRC_ATOP
            10 -> PorterDuff.Mode.DST_ATOP
            11 -> PorterDuff.Mode.XOR
            12 -> PorterDuff.Mode.ADD
            else -> PorterDuff.Mode.SRC_OVER
        }
    }
}
