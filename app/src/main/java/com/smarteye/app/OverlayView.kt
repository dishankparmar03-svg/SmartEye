package com.smarteye.app

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.View
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetectorResult

class OverlayView(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    private var results: ObjectDetectorResult? = null
    private var imageWidth = 1
    private var imageHeight = 1

    // Heatmap grid — 20x20 cells
    private val GRID_W = 20
    private val GRID_H = 20
    private val heatmap = Array(GRID_H) { FloatArray(GRID_W) }
    private val DECAY = 0.95f

    private val boxPaintPerson = Paint().apply {
        color = Color.parseColor("#FF7777")
        strokeWidth = 4f
        style = Paint.Style.STROKE
    }

    private val boxPaintPhone = Paint().apply {
        color = Color.parseColor("#FFD700")
        strokeWidth = 4f
        style = Paint.Style.STROKE
    }

    private val labelBgPaintPerson = Paint().apply {
        color = Color.parseColor("#FF7777")
        style = Paint.Style.FILL
    }

    private val labelBgPaintPhone = Paint().apply {
        color = Color.parseColor("#FFD700")
        style = Paint.Style.FILL
    }

    private val labelPaint = Paint().apply {
        color = Color.BLACK
        textSize = 36f
        style = Paint.Style.FILL
    }

    private val counterPaint = Paint().apply {
        color = Color.WHITE
        textSize = 72f
        typeface = Typeface.DEFAULT_BOLD
        style = Paint.Style.FILL
    }

    private val counterBgPaint = Paint().apply {
        color = Color.parseColor("#CC000000")
        style = Paint.Style.FILL
    }

    private val heatPaint = Paint().apply {
        style = Paint.Style.FILL
    }

    private val boxPaintOther = Paint().apply {
        color = Color.parseColor("#00FF88")
        strokeWidth = 4f
        style = Paint.Style.STROKE
    }

    private val labelBgPaintOther = Paint().apply {
        color = Color.parseColor("#00FF88")
        style = Paint.Style.FILL
    }

    private val prevFramePositions = mutableListOf<Pair<Int, Int>>()

    private var attentionScore = 100f
    private var activeMode = "SURVEILLANCE"

    private val attentionTextPaint = Paint().apply {
        color = Color.WHITE
        textSize = 80f
        typeface = Typeface.DEFAULT_BOLD
        style = Paint.Style.FILL
    }

    private val barBgPaint = Paint().apply {
        color = Color.parseColor("#44FFFFFF")
        style = Paint.Style.FILL
    }

    fun setAttentionScore(score: Float, mode: String) {
        attentionScore = score
        activeMode = mode
        invalidate()
    }
    fun setResults(result: ObjectDetectorResult, imgWidth: Int, imgHeight: Int) {
        results = result
        imageWidth = imgWidth
        imageHeight = imgHeight
        updateHeatmap(result, imgWidth, imgHeight)
        invalidate()
    }

    fun clear() {
        results = null
        invalidate()
    }

    private fun updateHeatmap(result: ObjectDetectorResult, imgW: Int, imgH: Int) {
        for (y in 0 until GRID_H)
            for (x in 0 until GRID_W)
                heatmap[y][x] *= DECAY

        val currentPositions = mutableListOf<Pair<Int, Int>>()
        for (detection in result.detections()) {
            val label = detection.categories().firstOrNull()?.categoryName() ?: continue
            if (label != "person") continue
            val box = detection.boundingBox()
            val cx = ((box.left + box.right) / 2f / imgW * GRID_W).toInt().coerceIn(0, GRID_W - 1)
            val cy = ((box.top + box.bottom) / 2f / imgH * GRID_H).toInt().coerceIn(0, GRID_H - 1)
            currentPositions.add(Pair(cx, cy))
        }

        for (curr in currentPositions) {
            val closest = prevFramePositions.minByOrNull { prev ->
                Math.abs(prev.first - curr.first) + Math.abs(prev.second - curr.second)
            }
            val moved = closest == null ||
                    Math.abs(closest.first - curr.first) > 1 ||
                    Math.abs(closest.second - curr.second) > 1

            if (moved) {
                for (dy in -2..2) for (dx in -2..2) {
                    val nx = (curr.first + dx).coerceIn(0, GRID_W - 1)
                    val ny = (curr.second + dy).coerceIn(0, GRID_H - 1)
                    val dist = Math.sqrt((dx * dx + dy * dy).toDouble()).toFloat()
                    heatmap[ny][nx] = (heatmap[ny][nx] + (2f / (dist + 1f))).coerceAtMost(5f)
                }
            }
        }

        prevFramePositions.clear()
        prevFramePositions.addAll(currentPositions)
    }

    private fun drawAttentionBar(canvas: Canvas) {
        val barHeight = 18f
        val barY = 0f
        val barWidth = width.toFloat() * (attentionScore / 100f)

        // Background
        canvas.drawRect(0f, barY, width.toFloat(), barY + barHeight, barBgPaint)

        // Foreground — green to red based on score
        val barPaint = Paint().apply {
            style = Paint.Style.FILL
            color = when {
                attentionScore >= 70f -> Color.parseColor("#00FF88")
                attentionScore >= 40f -> Color.parseColor("#FFD700")
                else -> Color.parseColor("#FF7777")
            }
        }
        canvas.drawRect(0f, barY, barWidth, barY + barHeight, barPaint)
    }

    private fun drawAttentionText(canvas: Canvas) {
        val label = "Attention: ${"%.0f".format(attentionScore)}%"
        val textWidth = attentionTextPaint.measureText(label)
        val x = width / 2f - textWidth / 2f
        val y = 110f

        // Shadow for readability
        val shadowPaint = Paint().apply {
            color = Color.parseColor("#AA000000")
            textSize = 80f
            typeface = Typeface.DEFAULT_BOLD
            style = Paint.Style.FILL
        }
        canvas.drawText(label, x + 2f, y + 2f, shadowPaint)

        // Colour based on score
        attentionTextPaint.color = when {
            attentionScore >= 70f -> Color.parseColor("#00FF88")
            attentionScore >= 40f -> Color.parseColor("#FFD700")
            else -> Color.parseColor("#FF7777")
        }
        canvas.drawText(label, x, y, attentionTextPaint)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val result = results ?: return

        val scaleX = width.toFloat() / imageWidth
        val scaleY = height.toFloat() / imageHeight

        // Draw heatmap
        drawHeatmap(canvas)

        var personCount = 0
        var phoneDetected = false

        for (detection in result.detections()) {
            val category = detection.categories().firstOrNull() ?: continue
            val label = category.categoryName()
            val conf = category.score()
            val box = detection.boundingBox()

            val rect = RectF(
                box.left * scaleX,
                box.top * scaleY,
                box.right * scaleX,
                box.bottom * scaleY
            )

            val isPhone = label == "cell phone"
            val isPerson = label == "person"
            val isOther = !isPhone && !isPerson

            if (isPerson) personCount++
            if (isPhone) phoneDetected = true

            val boxPaint = when {
                isPhone -> boxPaintPhone
                isPerson -> boxPaintPerson
                else -> boxPaintOther
            }
            val bgPaint = when {
                isPhone -> labelBgPaintPhone
                isPerson -> labelBgPaintPerson
                else -> labelBgPaintOther
            }

            canvas.drawRect(rect, boxPaint)

            val text = "$label ${"%.0f".format(conf * 100)}%"
            val textWidth = labelPaint.measureText(text)
            canvas.drawRect(rect.left, rect.top - 44f, rect.left + textWidth + 12f, rect.top, bgPaint)
            canvas.drawText(text, rect.left + 6f, rect.top - 10f, labelPaint)
        }

        // Draw people counter top-left
        val counterText = "People: $personCount"
        val counterWidth = counterPaint.measureText(counterText)
        canvas.drawRoundRect(16f, 16f, counterWidth + 48f, 96f, 12f, 12f, counterBgPaint)
        canvas.drawText(counterText, 32f, 78f, counterPaint)

        // Draw phone alert banner
        if (phoneDetected) {
            val alertPaint = Paint().apply {
                color = Color.parseColor("#CCFFD700")
                style = Paint.Style.FILL
            }
            val alertTextPaint = Paint().apply {
                color = Color.BLACK
                textSize = 48f
                typeface = Typeface.DEFAULT_BOLD
            }
            canvas.drawRect(0f, height - 100f, width.toFloat(), height.toFloat(), alertPaint)
            canvas.drawText(
                "PHONE DETECTED",
                width / 2f - alertTextPaint.measureText("PHONE DETECTED") / 2f,
                height - 38f,
                alertTextPaint
            )
        }
        // Draw attention score in classroom mode
        if (activeMode == "CLASSROOM") {
            drawAttentionBar(canvas)
            drawAttentionText(canvas)
        }
    }

    private fun drawHeatmap(canvas: Canvas) {
        val cellW = width.toFloat() / GRID_W
        val cellH = height.toFloat() / GRID_H

        for (y in 0 until GRID_H) {
            for (x in 0 until GRID_W) {
                val heat = heatmap[y][x]
                if (heat < 0.1f) continue
                val intensity = (heat / 5f).coerceIn(0f, 1f)
                // Blue -> Green -> Red colour ramp
                val color = heatColor(intensity)
                heatPaint.color = Color.argb((intensity * 120).toInt(), Color.red(color), Color.green(color), Color.blue(color))
                canvas.drawRect(
                    x * cellW, y * cellH,
                    (x + 1) * cellW, (y + 1) * cellH,
                    heatPaint
                )
            }
        }
    }

    private fun heatColor(t: Float): Int {
        return when {
            t < 0.5f -> {
                val s = t * 2f
                Color.rgb((s * 255).toInt(), 255, ((1f - s) * 255).toInt())
            }
            else -> {
                val s = (t - 0.5f) * 2f
                Color.rgb(255, ((1f - s) * 255).toInt(), 0)
            }
        }
    }
}