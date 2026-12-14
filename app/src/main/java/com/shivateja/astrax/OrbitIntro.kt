package com.shivateja.astrax

import android.animation.*
import android.app.Activity
import android.graphics.*
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import androidx.core.view.doOnPreDraw

/** Draw on top of the already-running browser, never hold the system splash. */
internal class OrbitIntro private constructor(host: Activity) : View(host) {
    companion object {
        fun show(host: Activity) {
            val overlay = OrbitIntro(host)
            host.addContentView(overlay, ViewGroup.LayoutParams(-1, -1))
            overlay.doOnPreDraw { overlay.timeline.start() }
        }
    }

    private val dp = resources.displayMetrics.density
    private val mark = requireNotNull(context.getDrawable(R.drawable.astrax_home_mark)).mutate().apply {
        setTint(Color.rgb(69, 237, 232))
        setBounds(-24, -24, 24, 24)
    }
    private val title = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        textSize = 40f
    }
    private val wordWidth = title.measureText("Astra")
    private val credit = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 10f
        letterSpacing = .26f
        color = Color.rgb(194, 211, 229)
    }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = .85f
        strokeCap = Paint.Cap.ROUND
        color = Color.WHITE
    }
    private val halo = Paint().apply {
        shader = RadialGradient(0f, 0f, 155f, 0x1828cbe0, Color.TRANSPARENT, Shader.TileMode.CLAMP)
    }
    private var time = 0f
    private val timeline = ValueAnimator.ofFloat(0f, 2350f).apply {
        duration = 2350
        interpolator = LinearInterpolator()
        addUpdateListener {
            time = it.animatedValue as Float
            alpha = 1f - phase(2110f, 2350f)
            invalidate()
        }
        addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                val view = this@OrbitIntro
                (view.parent as? ViewGroup)?.removeView(view)
            }
        })
    }
    init {
        setBackgroundColor(Color.BLACK)
        contentDescription = "Skip AstraX intro"
        setOnClickListener { timeline.end() }
    }

    override fun onDetachedFromWindow() {
        timeline.removeAllListeners()
        timeline.cancel()
        super.onDetachedFromWindow()
    }

    private fun phase(start: Float, end: Float): Float {
        val t = ((time - start) / (end - start)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    override fun onDraw(canvas: Canvas) {
        val zoom = phase(0f, 540f)
        val orbit = phase(410f, 925f)
        val reveal = phase(770f, 1160f)
        val sign = phase(1450f, 1790f)
        canvas.translate(width / 2f, height / 2f - 8f * dp)
        canvas.scale(dp, dp)
        canvas.drawCircle(0f, 0f, 155f, halo)
        ring.alpha = (205 * 4 * orbit * (1 - orbit)).toInt()
        canvas.drawArc(-30f, -30f, 30f, 30f, -70f + orbit * 210, 360f * (1f - kotlin.math.abs(2f * orbit - 1f)), false, ring)
        val x = reveal * wordWidth / 2
        canvas.save()
        canvas.clipRect(x - 23f - reveal * wordWidth, -30f, x - 23f, 30f)
        title.alpha = (255 * reveal).toInt()
        canvas.drawText("Astra", x - 23f - wordWidth, 14f, title)
        canvas.restore()
        canvas.save()
        canvas.translate(x, 0f)
        val scale = 1f + 4.2f * (1 - zoom)
        canvas.scale(scale, scale)
        mark.alpha = (255 * phase(0f, 230f)).toInt()
        mark.draw(canvas)
        canvas.restore()
        credit.alpha = (255 * sign).toInt()
        canvas.drawText("MADE BY TSP", 0f, height / (2f * dp) - 46f - 7f * sign, credit)
    }
}
