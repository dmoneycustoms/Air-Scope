package com.ns.airscope

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.os.SystemClock
import android.view.View
import kotlin.math.exp
import kotlin.math.sin

/** Field lines bending around an invisible plume, the effect BOS makes visible. */
class SplashView(context: Context) : View(context) {
    private val start = SystemClock.uptimeMillis()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val unit = resources.displayMetrics.density

    override fun onDraw(canvas: Canvas) {
        val t = (SystemClock.uptimeMillis() - start) / 1000f
        canvas.drawColor(Color.rgb(4, 6, 10))
        val cx = width / 2f
        val cy = height * 0.4f
        val radius = width * 0.3f
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.5f * unit
        for (line in -10..10) {
            val base = cy + line * radius / 9f
            path.reset()
            for (step in 0..80) {
                val x = width * step / 80f
                val dx = (x - cx) / (radius * 0.6f)
                val dy = (base - cy) / radius
                val bend = exp(-(dx * dx + dy * dy)) * sin(dy * 7f + dx * 3f - t * 5f)
                val y = base + bend * 22f * unit
                if (step == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            paint.color = Color.argb(200 - kotlin.math.abs(line) * 16, 62, 230, 209)
            canvas.drawPath(path, paint)
        }
        paint.color = Color.rgb(255, 184, 77)
        canvas.drawCircle(cx, cy, radius * (1.2f + 0.03f * sin(t * 3f)), paint)

        paint.style = Paint.Style.FILL
        paint.textAlign = Paint.Align.CENTER
        paint.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        paint.letterSpacing = 0.3f
        paint.color = Color.WHITE
        paint.textSize = width * 0.1f
        canvas.drawText("AIRSCOPE", cx, height * 0.72f, paint)
        paint.color = Color.rgb(62, 230, 209)
        paint.textSize = width * 0.035f
        canvas.drawText("NSCB TECHNOLOGIES", cx, height * 0.72f + width * 0.09f, paint)
        postInvalidateOnAnimation()
    }
}
