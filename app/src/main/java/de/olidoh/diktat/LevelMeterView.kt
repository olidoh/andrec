package de.olidoh.diktat

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import com.google.android.material.color.MaterialColors

/**
 * Pegelbalken mit Schwellen-Markierung.
 * Rot = laut genug (wird übernommen), grau = zu leise. Der senkrechte Strich zeigt die Schwelle.
 */
class LevelMeterView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    /** Pegel in dB, wie ihn die Spracherkennung liefert (ca. -2 … 10) */
    var levelDb: Float = -100f
        set(v) { field = v; peakDb = maxOf(peakDb - 0.15f, v); invalidate() }

    /** Schwelle in dB; Werte unter -50 = kein Filter */
    var thresholdDb: Float = 0f
        set(v) { field = v; invalidate() }

    private var peakDb = -100f
    private val d = resources.displayMetrics.density
    private val track = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 3 * d }
    private val rect = RectF()

    private val colPrimary = MaterialColors.getColor(this, com.google.android.material.R.attr.colorPrimary)
    private val colQuiet = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOutline)
    private val colTrack = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOutlineVariant)
    private val colMark = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface)

    fun reset() { levelDb = -100f; peakDb = -100f; invalidate() }

    private fun frac(db: Float) = ((db + 2f) / 12f).coerceIn(0f, 1f)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), (18 * d).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        val h = 10 * d
        val top = (height - h) / 2
        val r = h / 2
        track.color = colTrack
        rect.set(0f, top, width.toFloat(), top + h)
        canvas.drawRoundRect(rect, r, r, track)

        val loud = levelDb >= thresholdDb
        fill.color = if (loud) colPrimary else colQuiet
        val w = width * frac(levelDb)
        if (w > 0) {
            rect.set(0f, top, maxOf(w, h), top + h)
            canvas.drawRoundRect(rect, r, r, fill)
        }
        // kurzer Spitzenwert-Strich
        val px = width * frac(peakDb)
        if (peakDb > -50) {
            fill.color = if (peakDb >= thresholdDb) colPrimary else colQuiet
            canvas.drawRect(px - 1.5f * d, top, px + 1.5f * d, top + h, fill)
        }
        // Schwelle
        if (thresholdDb > -50f) {
            mark.color = colMark
            val x = width * frac(thresholdDb)
            canvas.drawLine(x, 0f, x, height.toFloat(), mark)
        }
    }
}
