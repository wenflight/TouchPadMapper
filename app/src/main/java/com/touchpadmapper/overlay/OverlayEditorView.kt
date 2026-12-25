package com.touchpadmapper.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import com.touchpadmapper.model.MappingNode
import com.touchpadmapper.model.MappingType
import kotlin.math.hypot
import kotlin.math.min

/**
 * Fullscreen transparent overlay canvas that renders mapping markers.
 * In edit mode, users drag nodes directly over game controls or tap to configure them.
 */
class OverlayEditorView(
    context: Context,
    private val onNodeTapped: (MappingNode) -> Unit,
    private val onNodesMoved: () -> Unit
) : View(context) {

    var nodes: MutableList<MappingNode> = mutableListOf()
    var editMode: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    private var draggedNode: MappingNode? = null
    private var downX = 0f
    private var downY = 0f
    private var movedBeyondTap = false

    private val bgDimPaint = Paint().apply {
        color = Color.argb(70, 0, 0, 0)
        style = Paint.Style.FILL
    }

    private val buttonFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(140, 33, 150, 243)
        style = Paint.Style.FILL
    }

    private val stickFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(90, 76, 175, 80)
        style = Paint.Style.FILL
    }

    private val cameraFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(80, 255, 152, 0)
        style = Paint.Style.FILL
    }

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 4f
    }

    private val dashedStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(210, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = 3f
        pathEffect = DashPathEffect(floatArrayOf(12f, 10f), 0f)
    }

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 36f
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

        val alphaScale = if (editMode) 1.0f else 0.35f

        for (node in nodes) {
            val cx = node.normX * width
            val cy = node.normY * height

            when (node.type) {
                MappingType.BUTTON -> {
                    val r = 46f
                    buttonFillPaint.alpha = (150 * alphaScale).toInt()
                    strokePaint.alpha = (230 * alphaScale).toInt()
                    textPaint.alpha = (255 * alphaScale).toInt()
                    canvas.drawCircle(cx, cy, r, buttonFillPaint)
                    canvas.drawCircle(cx, cy, r, strokePaint)
                    canvas.drawText(node.key.label, cx, cy + 12f, textPaint)
                }
                MappingType.LEFT_STICK -> {
                    val r = (node.normRadius * minDim).coerceAtLeast(70f)
                    stickFillPaint.alpha = (100 * alphaScale).toInt()
                    strokePaint.alpha = (220 * alphaScale).toInt()
                    textPaint.alpha = (255 * alphaScale).toInt()
                    canvas.drawCircle(cx, cy, r, stickFillPaint)
                    canvas.drawCircle(cx, cy, r, strokePaint)
                    canvas.drawCircle(cx, cy, 24f, strokePaint)
                    canvas.drawText("L", cx, cy + 12f, textPaint)
                }
                MappingType.RIGHT_STICK_CAMERA -> {
                    val r = (node.normRadius * minDim).coerceAtLeast(80f)
                    cameraFillPaint.alpha = (90 * alphaScale).toInt()
                    dashedStrokePaint.alpha = (220 * alphaScale).toInt()
                    textPaint.alpha = (255 * alphaScale).toInt()
                    canvas.drawCircle(cx, cy, r, cameraFillPaint)
                    canvas.drawCircle(cx, cy, r, dashedStrokePaint)
                    canvas.drawText("R 视角", cx, cy + 12f, textPaint)
                }
            }
        }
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
                draggedNode = findNodeAt(event.x, event.y, minDim)
                return draggedNode != null
            }
            MotionEvent.ACTION_MOVE -> {
                val node = draggedNode ?: return false
                if (hypot((event.x - downX).toDouble(), (event.y - downY).toDouble()) > 16.0) {
                    movedBeyondTap = true
                }
                node.normX = (event.x / width.toFloat()).coerceIn(0.03f, 0.97f)
                node.normY = (event.y / height.toFloat()).coerceIn(0.05f, 0.95f)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val node = draggedNode
                draggedNode = null
                if (node != null) {
                    if (!movedBeyondTap) {
                        onNodeTapped(node)
                    } else {
                        onNodesMoved()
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
                MappingType.BUTTON -> 58f
                MappingType.LEFT_STICK, MappingType.RIGHT_STICK_CAMERA ->
                    (node.normRadius * minDim).coerceAtLeast(75f)
            }
            if (hypot((x - cx).toDouble(), (y - cy).toDouble()) <= hitRadius) {
                return node
            }
        }
        return null
    }
}
