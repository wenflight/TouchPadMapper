package com.touchpadmapper.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import com.touchpadmapper.model.IconStyle
import com.touchpadmapper.model.InputKeyRegistry
import com.touchpadmapper.model.MappingNode
import com.touchpadmapper.model.MappingType
import kotlin.math.hypot
import kotlin.math.min

class OverlayEditorView(
    context: Context,
    private val onNodeTapped: (MappingNode) -> Unit,
    private val onNodesMoved: () -> Unit,
    private val onNodeDeleted: (MappingNode) -> Unit
) : View(context) {

    var nodes: MutableList<MappingNode> = mutableListOf()

    var iconStyle: IconStyle = IconStyle.XBOX
        set(value) {
            field = value
            invalidate()
        }

    var miniBadgeMode: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    var badgeAlpha: Float = 0.65f
        set(value) {
            field = value.coerceIn(0.15f, 1.0f)
            invalidate()
        }

    var editMode: Boolean = false
        set(value) {
            field = value
            if (!value) {
                draggedNode = null
                hoveringTrash = false
            }
            invalidate()
        }

    private var draggedNode: MappingNode? = null
    private var hoveringTrash = false
    private var downX = 0f
    private var downY = 0f
    private var movedBeyondTap = false

    private val density = resources.displayMetrics.density
    private val trashRect = RectF()
    private val keycapRect = RectF()

    private val bgDimPaint = Paint().apply {
        color = Color.argb(85, 0, 0, 0)
        style = Paint.Style.FILL
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val darkCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(205, 15, 23, 42)
        style = Paint.Style.FILL
    }

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2.2f * density
    }

    private val dashedStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(200, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
        pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f)
    }

    private val crosshairPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(180, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * density
    }

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }

    private val trashBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val trashTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 13f * density
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return
        val minDim = min(width, height).toFloat()

        if (editMode) {
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgDimPaint)
        }

        val isMini = !editMode && miniBadgeMode
        val alphaScale = if (editMode) 1.0f else badgeAlpha

        for (node in nodes) {
            val cx = node.normX * width
            val cy = node.normY * height
            val isDraggingThis = editMode && draggedNode?.id == node.id

            when (node.type) {
                MappingType.BUTTON -> drawButtonNode(canvas, node, cx, cy, isMini, alphaScale, isDraggingThis)
                MappingType.LEFT_STICK -> drawLeftStickNode(canvas, node, cx, cy, minDim, isMini, alphaScale, isDraggingThis)
                MappingType.RIGHT_STICK_CAMERA -> drawRightCameraNode(canvas, node, cx, cy, minDim, isMini, alphaScale, isDraggingThis)
            }
        }

        if (editMode && draggedNode != null) {
            drawTrashZone(canvas)
        }
    }

    private fun drawButtonNode(
        canvas: Canvas,
        node: MappingNode,
        cx: Float,
        cy: Float,
        isMini: Boolean,
        alphaScale: Float,
        highlighted: Boolean
    ) {
        val code = node.resolvedKeyCode()
        val label = InputKeyRegistry.labelFor(code, iconStyle)
        val accent = InputKeyRegistry.accentColorFor(code, iconStyle)
        val isKeycap = InputKeyRegistry.isKeyboardOrMouseCode(code)
        val radius = if (isMini) 14f * density else 24f * density

        if (isMini) {
            darkCorePaint.alpha = (210 * alphaScale).toInt()
            strokePaint.color = accent
            strokePaint.strokeWidth = 2f * density
            strokePaint.alpha = (240 * alphaScale).toInt()

            if (isKeycap) {
                keycapRect.set(cx - radius, cy - radius * 0.85f, cx + radius, cy + radius * 0.85f)
                canvas.drawRoundRect(keycapRect, 6f * density, 6f * density, darkCorePaint)
                canvas.drawRoundRect(keycapRect, 6f * density, 6f * density, strokePaint)
            } else {
                canvas.drawCircle(cx, cy, radius, darkCorePaint)
                canvas.drawCircle(cx, cy, radius, strokePaint)
            }

            textPaint.color = if (!isKeycap && iconStyle == IconStyle.PLAYSTATION) accent else Color.WHITE
            textPaint.textSize = (if (label.length > 2) 8.5f else 11f) * density
            textPaint.alpha = (255 * alphaScale).toInt()
            drawCenteredText(canvas, label, cx, cy, textPaint)
        } else {
            fillPaint.color = accent
            fillPaint.alpha = ((if (highlighted) 220 else 165) * alphaScale).toInt()
            strokePaint.color = if (highlighted) Color.YELLOW else Color.WHITE
            strokePaint.strokeWidth = (if (highlighted) 3f else 2f) * density
            strokePaint.alpha = (240 * alphaScale).toInt()

            if (isKeycap) {
                keycapRect.set(cx - radius, cy - radius * 0.82f, cx + radius, cy + radius * 0.82f)
                canvas.drawRoundRect(keycapRect, 8f * density, 8f * density, fillPaint)
                canvas.drawRoundRect(keycapRect, 8f * density, 8f * density, strokePaint)
            } else {
                canvas.drawCircle(cx, cy, radius, fillPaint)
                canvas.drawCircle(cx, cy, radius, strokePaint)
            }

            textPaint.color = Color.WHITE
            textPaint.textSize = (if (label.length > 2) 11f else 15f) * density
            textPaint.alpha = (255 * alphaScale).toInt()
            drawCenteredText(canvas, label, cx, cy, textPaint)
        }
    }

    private fun drawLeftStickNode(
        canvas: Canvas,
        node: MappingNode,
        cx: Float,
        cy: Float,
        minDim: Float,
        isMini: Boolean,
        alphaScale: Float,
        highlighted: Boolean
    ) {
        val outerR = (node.normRadius * minDim).coerceAtLeast(36f * density)
        val label = if (node.enableWasd && !isMini) "${iconStyle.leftStickLabel()}/WASD" else iconStyle.leftStickLabel()

        if (isMini) {
            dashedStrokePaint.color = Color.rgb(74, 222, 128)
            dashedStrokePaint.alpha = (110 * alphaScale).toInt()
            canvas.drawCircle(cx, cy, outerR, dashedStrokePaint)

            val badgeR = 14f * density
            darkCorePaint.alpha = (200 * alphaScale).toInt()
            canvas.drawCircle(cx, cy, badgeR, darkCorePaint)
            strokePaint.color = Color.rgb(74, 222, 128)
            strokePaint.strokeWidth = 1.8f * density
            strokePaint.alpha = (230 * alphaScale).toInt()
            canvas.drawCircle(cx, cy, badgeR, strokePaint)

            textPaint.color = Color.WHITE
            textPaint.textSize = 10f * density
            textPaint.alpha = (255 * alphaScale).toInt()
            drawCenteredText(canvas, label, cx, cy, textPaint)
        } else {
            fillPaint.color = Color.rgb(34, 197, 94)
            fillPaint.alpha = ((if (highlighted) 130 else 80) * alphaScale).toInt()
            canvas.drawCircle(cx, cy, outerR, fillPaint)

            strokePaint.color = if (highlighted) Color.YELLOW else Color.WHITE
            strokePaint.strokeWidth = 2f * density
            strokePaint.alpha = (220 * alphaScale).toInt()
            canvas.drawCircle(cx, cy, outerR, strokePaint)
            canvas.drawCircle(cx, cy, 16f * density, strokePaint)

            textPaint.color = Color.WHITE
            textPaint.textSize = 12f * density
            textPaint.alpha = (255 * alphaScale).toInt()
            drawCenteredText(canvas, label, cx, cy, textPaint)
        }
    }

    private fun drawRightCameraNode(
        canvas: Canvas,
        node: MappingNode,
        cx: Float,
        cy: Float,
        minDim: Float,
        isMini: Boolean,
        alphaScale: Float,
        highlighted: Boolean
    ) {
        val outerR = (node.normRadius * minDim).coerceAtLeast(42f * density)
        val label = iconStyle.rightStickLabel()

        if (isMini) {
            dashedStrokePaint.color = Color.rgb(251, 146, 60)
            dashedStrokePaint.alpha = (95 * alphaScale).toInt()
            canvas.drawCircle(cx, cy, outerR, dashedStrokePaint)

            val cross = 8f * density
            crosshairPaint.alpha = (180 * alphaScale).toInt()
            canvas.drawLine(cx - cross, cy, cx + cross, cy, crosshairPaint)
            canvas.drawLine(cx, cy - cross, cx, cy + cross, crosshairPaint)

            val badgeR = 13f * density
            darkCorePaint.alpha = (200 * alphaScale).toInt()
            canvas.drawCircle(cx, cy, badgeR, darkCorePaint)
            strokePaint.color = Color.rgb(251, 146, 60)
            strokePaint.strokeWidth = 1.8f * density
            strokePaint.alpha = (230 * alphaScale).toInt()
            canvas.drawCircle(cx, cy, badgeR, strokePaint)

            textPaint.color = Color.WHITE
            textPaint.textSize = 10f * density
            textPaint.alpha = (255 * alphaScale).toInt()
            drawCenteredText(canvas, label, cx, cy, textPaint)
        } else {
            fillPaint.color = Color.rgb(249, 115, 22)
            fillPaint.alpha = ((if (highlighted) 120 else 75) * alphaScale).toInt()
            canvas.drawCircle(cx, cy, outerR, fillPaint)

            dashedStrokePaint.color = if (highlighted) Color.YELLOW else Color.WHITE
            dashedStrokePaint.alpha = (230 * alphaScale).toInt()
            canvas.drawCircle(cx, cy, outerR, dashedStrokePaint)

            textPaint.color = Color.WHITE
            textPaint.textSize = 12f * density
            textPaint.alpha = (255 * alphaScale).toInt()
            drawCenteredText(canvas, "$label / 鼠标视角", cx, cy, textPaint)
        }
    }

    private fun drawTrashZone(canvas: Canvas) {
        val zoneW = 180f * density
        val zoneH = 44f * density
        val left = (width - zoneW) / 2f
        val top = height - zoneH - 22f * density
        trashRect.set(left, top, left + zoneW, top + zoneH)

        trashBgPaint.color = if (hoveringTrash) {
            Color.argb(235, 220, 38, 38)
        } else {
            Color.argb(185, 153, 27, 27)
        }
        canvas.drawRoundRect(trashRect, 22f * density, 22f * density, trashBgPaint)
        drawCenteredText(
            canvas,
            if (hoveringTrash) "松手立即删除" else "拖到此处删除",
            trashRect.centerX(),
            trashRect.centerY(),
            trashTextPaint
        )
    }

    private fun drawCenteredText(canvas: Canvas, text: String, cx: Float, cy: Float, paint: Paint) {
        val offset = (paint.descent() + paint.ascent()) / 2f
        canvas.drawText(text, cx, cy - offset, paint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!editMode) return false
        val minDim = min(width, height).toFloat().coerceAtLeast(1f)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                movedBeyondTap = false
                hoveringTrash = false
                draggedNode = findNodeAt(event.x, event.y, minDim)
                invalidate()
                return draggedNode != null
            }
            MotionEvent.ACTION_MOVE -> {
                val node = draggedNode ?: return false
                if (hypot((event.x - downX).toDouble(), (event.y - downY).toDouble()) > 12f * density) {
                    movedBeyondTap = true
                }
                node.normX = (event.x / width.toFloat()).coerceIn(0.03f, 0.97f)
                node.normY = (event.y / height.toFloat()).coerceIn(0.05f, 0.95f)
                hoveringTrash = trashRect.contains(event.x, event.y)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val node = draggedNode
                val shouldDelete = hoveringTrash && movedBeyondTap
                draggedNode = null
                hoveringTrash = false
                invalidate()
                if (node != null) {
                    when {
                        shouldDelete -> onNodeDeleted(node)
                        !movedBeyondTap -> onNodeTapped(node)
                        else -> onNodesMoved()
                    }
                }
                return true
            }
        }
        return false
    }

    private fun findNodeAt(x: Float, y: Float, minDim: Float): MappingNode? {
        for (node in nodes.asReversed()) {
            val cx = node.normX * width
            val cy = node.normY * height
            val hitRadius = when (node.type) {
                MappingType.BUTTON -> 28f * density
                MappingType.LEFT_STICK, MappingType.RIGHT_STICK_CAMERA ->
                    (node.normRadius * minDim).coerceAtLeast(38f * density)
            }
            if (hypot((x - cx).toDouble(), (y - cy).toDouble()) <= hitRadius) {
                return node
            }
        }
        return null
    }
}
