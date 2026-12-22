package com.bluedeck.auto

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface

/**
 * Images BlueDeck draws itself for the car screen. Each one is a self-contained dark card, so it reads the
 * same on the host's dark and light themes. Neutral greys; green only for charge; red only for a warning.
 */
internal object AutoBitmaps {
    private const val CARD = 0xFF1E2227.toInt()
    private const val TRACK = 0xFF353B42.toInt()
    private const val INK = 0xFFF1F3F4.toInt()
    private const val INK_DIM = 0xFFA9B0B8.toInt()
    private const val PICTO = 0xFF4A5159.toInt()
    const val GREEN = 0xFF34C77B.toInt()
    const val RED = 0xFFF2564B.toInt()

    private fun paint(color: Int, size: Float = 0f, bold: Boolean = false) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        if (size > 0f) {
            textSize = size
            typeface = Typeface.create("sans-serif-medium", if (bold) Typeface.BOLD else Typeface.NORMAL)
        }
    }

    /** Shrinks the text until it fits [maxWidth]. */
    private fun fit(p: Paint, text: String, maxWidth: Float) {
        while (p.measureText(text) > maxWidth && p.textSize > 12f) p.textSize -= 2f
    }

    /**
     * Wide charge bar: charge percent in big numerals on the left, range on the right, a rounded track with
     * the charge as green fill and a thin tick at the charge limit.
     */
    fun chargeBar(soc: Int, limit: Int?, rangeText: String, charging: Boolean): Bitmap {
        val w = 480
        val h = 168
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), 28f, 28f, paint(CARD))
        val pad = 28f
        val socText = soc.coerceIn(0, 100).toString()
        val num = paint(INK, 84f)
        c.drawText(socText, pad, 92f, num)
        val numW = num.measureText(socText)
        val pct = paint(INK_DIM, 36f)
        c.drawText("%", pad + numW + 4f, 92f, pct)
        val range = paint(INK, 40f)
        range.textAlign = Paint.Align.RIGHT
        fit(range, rangeText, 200f)
        c.drawText(rangeText, w - pad, 92f, range)

        val left = pad
        val right = w - pad
        val top = 112f
        val bottom = 136f
        val r = (bottom - top) / 2f
        c.drawRoundRect(RectF(left, top, right, bottom), r, r, paint(TRACK))
        val fillRight = left + (right - left) * soc.coerceIn(0, 100) / 100f
        if (fillRight - left > 2f) {
            val save = c.save()
            c.clipRect(left, top, fillRight, bottom)
            c.drawRoundRect(RectF(left, top, right, bottom), r, r, paint(GREEN))
            c.restoreToCount(save)
        }
        if (limit != null && limit in 1..100) {
            val x = left + (right - left) * limit / 100f
            c.drawRoundRect(RectF(x - 2f, top - 8f, x + 2f, bottom + 8f), 2f, 2f, paint(INK))
        }
        return bmp
    }

    /**
     * Health tile: [value] in big numerals with a small [unit] under it. A tire tile also carries a tiny top view
     * of the car with the wheel it belongs to marked ([wheel] 0 front left, 1 front right, 2 rear left, 3 rear right).
     */
    fun tile(value: String, unit: String, warn: Boolean, wheel: Int? = null): Bitmap {
        val s = 192
        val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawRoundRect(RectF(0f, 0f, s.toFloat(), s.toFloat()), 28f, 28f, paint(CARD))
        val ink = if (warn) RED else INK
        val num = paint(ink, 88f)
        num.textAlign = Paint.Align.CENTER
        fit(num, value, s - 28f)
        val u = paint(if (warn) RED else INK_DIM, 26f)
        u.textAlign = Paint.Align.CENTER
        if (wheel != null) {
            drawCarTop(c, s / 2f, 20f, wheel, if (warn) RED else INK)
            c.drawText(value, s / 2f, 128f, num)
            c.drawText(unit, s / 2f, 164f, u)
        } else {
            c.drawText(value, s / 2f, 112f, num)
            c.drawText(unit, s / 2f, 152f, u)
        }
        return bmp
    }

    /** Square card holding the car render, for the media listing (its artwork slots are square). */
    fun carCard(render: Bitmap): Bitmap {
        val s = 384
        val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawRoundRect(RectF(0f, 0f, s.toFloat(), s.toFloat()), 44f, 44f, paint(CARD))
        val w = s - 16f
        val h = w * render.height / render.width
        c.drawBitmap(render, null, RectF(8f, (s - h) / 2f, 8f + w, (s + h) / 2f), Paint(Paint.FILTER_BITMAP_FLAG))
        return bmp
    }

    /** Square tile: a big word or number, a caption, and optionally a charge bar with the limit tick. */
    fun card(value: String, caption: String, accent: Int = INK, soc: Int? = null, limit: Int? = null): Bitmap {
        val s = 256
        val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawRoundRect(RectF(0f, 0f, s.toFloat(), s.toFloat()), 32f, 32f, paint(CARD))
        val num = paint(accent, 84f)
        num.textAlign = Paint.Align.CENTER
        fit(num, value, s - 32f)
        val cap = paint(INK_DIM, 28f)
        cap.textAlign = Paint.Align.CENTER
        fit(cap, caption, s - 24f)
        val y = if (soc != null) 120f else 140f
        c.drawText(value, s / 2f, y, num)
        c.drawText(caption, s / 2f, y + 48f, cap)
        if (soc != null) {
            val left = 28f
            val right = s - 28f
            val top = 196f
            val bottom = 216f
            c.drawRoundRect(RectF(left, top, right, bottom), 10f, 10f, paint(TRACK))
            val fill = left + (right - left) * soc.coerceIn(0, 100) / 100f
            if (fill - left > 2f) {
                val save = c.save()
                c.clipRect(left, top, fill, bottom)
                c.drawRoundRect(RectF(left, top, right, bottom), 10f, 10f, paint(GREEN))
                c.restoreToCount(save)
            }
            if (limit != null && limit in 1..100) {
                val x = left + (right - left) * limit / 100f
                c.drawRoundRect(RectF(x - 2f, top - 8f, x + 2f, bottom + 8f), 2f, 2f, paint(INK))
            }
        }
        return bmp
    }

    private fun drawCarTop(c: Canvas, cx: Float, top: Float, wheel: Int, mark: Int) {
        val body = paint(PICTO).apply { style = Paint.Style.STROKE; strokeWidth = 3f }
        c.drawRoundRect(RectF(cx - 12f, top, cx + 12f, top + 44f), 8f, 8f, body)
        for (i in 0..3) {
            val x = if (i % 2 == 0) cx - 20f else cx + 14f
            val y = if (i < 2) top + 4f else top + 26f
            c.drawRoundRect(RectF(x, y, x + 6f, y + 14f), 2f, 2f, paint(if (i == wheel) mark else PICTO))
        }
    }
}
