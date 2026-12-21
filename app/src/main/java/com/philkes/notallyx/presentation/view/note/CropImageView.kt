package com.philkes.notallyx.presentation.view.note

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import com.philkes.notallyx.presentation.dp
import kotlin.math.abs

/**
 * Shows an image with a crop frame. Dragging a corner resizes the frame, dragging inside moves it.
 * [crop] is the frame as fractions of the image, as stored in [InlineImage.crop].
 */
class CropImageView(context: Context, private val bitmap: Bitmap, initial: RectF?) : View(context) {

    /** The frame in fractions of the image. */
    val crop = RectF(initial ?: RectF(0f, 0f, 1f, 1f))

    private val imageRect = RectF()
    private val frame = RectF()
    private val dimPaint = Paint().apply { color = 0x99000000.toInt() }
    private val framePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 2.dp.toFloat()
        }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val touchSlop = 32.dp.toFloat()
    private val minSize = 24.dp.toFloat()

    private enum class Drag {
        NONE,
        MOVE,
        TOP_LEFT,
        TOP_RIGHT,
        BOTTOM_LEFT,
        BOTTOM_RIGHT,
    }

    private var drag = Drag.NONE
    private var lastX = 0f
    private var lastY = 0f

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val maxHeight = (resources.displayMetrics.heightPixels * 0.6f).toInt()
        val height =
            (width.toFloat() * bitmap.height / bitmap.width).toInt().coerceAtMost(maxHeight)
        setMeasuredDimension(width, height + paddingTop + paddingBottom)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val availableWidth = (w - paddingLeft - paddingRight).toFloat()
        val availableHeight = (h - paddingTop - paddingBottom).toFloat()
        val scale = minOf(availableWidth / bitmap.width, availableHeight / bitmap.height)
        val width = bitmap.width * scale
        val height = bitmap.height * scale
        val left = paddingLeft + (availableWidth - width) / 2
        val top = paddingTop + (availableHeight - height) / 2
        imageRect.set(left, top, left + width, top + height)
        updateFrame()
    }

    private fun updateFrame() {
        frame.set(
            imageRect.left + crop.left * imageRect.width(),
            imageRect.top + crop.top * imageRect.height(),
            imageRect.left + crop.right * imageRect.width(),
            imageRect.top + crop.bottom * imageRect.height(),
        )
    }

    private fun updateCrop() {
        crop.set(
            (frame.left - imageRect.left) / imageRect.width(),
            (frame.top - imageRect.top) / imageRect.height(),
            (frame.right - imageRect.left) / imageRect.width(),
            (frame.bottom - imageRect.top) / imageRect.height(),
        )
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawBitmap(bitmap, null, imageRect, bitmapPaint)
        // Darken everything outside the frame
        canvas.drawRect(imageRect.left, imageRect.top, imageRect.right, frame.top, dimPaint)
        canvas.drawRect(imageRect.left, frame.bottom, imageRect.right, imageRect.bottom, dimPaint)
        canvas.drawRect(imageRect.left, frame.top, frame.left, frame.bottom, dimPaint)
        canvas.drawRect(frame.right, frame.top, imageRect.right, frame.bottom, dimPaint)
        canvas.drawRect(frame, framePaint)
        val radius = 6.dp.toFloat()
        for (x in listOf(frame.left, frame.right)) {
            for (y in listOf(frame.top, frame.bottom)) canvas.drawCircle(x, y, radius, handlePaint)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                drag = dragAt(event.x, event.y)
                lastX = event.x
                lastY = event.y
                // Keep the surrounding dialog from scrolling while the frame moves
                if (drag != Drag.NONE) parent?.requestDisallowInterceptTouchEvent(true)
                return drag != Drag.NONE
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - lastX
                val dy = event.y - lastY
                lastX = event.x
                lastY = event.y
                applyDrag(dx, dy)
                updateCrop()
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> drag = Drag.NONE
        }
        return super.onTouchEvent(event)
    }

    private fun dragAt(x: Float, y: Float): Drag {
        fun near(px: Float, py: Float) = abs(x - px) < touchSlop && abs(y - py) < touchSlop
        return when {
            near(frame.left, frame.top) -> Drag.TOP_LEFT
            near(frame.right, frame.top) -> Drag.TOP_RIGHT
            near(frame.left, frame.bottom) -> Drag.BOTTOM_LEFT
            near(frame.right, frame.bottom) -> Drag.BOTTOM_RIGHT
            frame.contains(x, y) -> Drag.MOVE
            else -> Drag.NONE
        }
    }

    private fun applyDrag(dx: Float, dy: Float) {
        when (drag) {
            Drag.NONE -> Unit
            Drag.MOVE -> {
                val moveX = clamp(dx, imageRect.left - frame.left, imageRect.right - frame.right)
                val moveY = clamp(dy, imageRect.top - frame.top, imageRect.bottom - frame.bottom)
                frame.offset(moveX, moveY)
            }
            Drag.TOP_LEFT -> {
                frame.left = clamp(frame.left + dx, imageRect.left, frame.right - minSize)
                frame.top = clamp(frame.top + dy, imageRect.top, frame.bottom - minSize)
            }
            Drag.TOP_RIGHT -> {
                frame.right = clamp(frame.right + dx, frame.left + minSize, imageRect.right)
                frame.top = clamp(frame.top + dy, imageRect.top, frame.bottom - minSize)
            }
            Drag.BOTTOM_LEFT -> {
                frame.left = clamp(frame.left + dx, imageRect.left, frame.right - minSize)
                frame.bottom = clamp(frame.bottom + dy, frame.top + minSize, imageRect.bottom)
            }
            Drag.BOTTOM_RIGHT -> {
                frame.right = clamp(frame.right + dx, frame.left + minSize, imageRect.right)
                frame.bottom = clamp(frame.bottom + dy, frame.top + minSize, imageRect.bottom)
            }
        }
    }

    /** Like coerceIn, but tolerates an empty range from a frame below the minimum size. */
    private fun clamp(value: Float, min: Float, max: Float) =
        if (max < min) min else value.coerceIn(min, max)

    /** Shows the whole image again. */
    fun reset() {
        crop.set(0f, 0f, 1f, 1f)
        updateFrame()
        invalidate()
    }
}
