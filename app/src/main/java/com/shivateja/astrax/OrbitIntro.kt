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
        private var played = false
        fun show(host: Activity) {
            if (played) return
            played = true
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
        strokeWidth = 1.2f
        strokeCap = Paint.Cap.ROUND
        color = Color.CYAN
    }
    private val halo = Paint().apply {
        shader = RadialGradient(0f, 0f, 155f, 0x2828cbe0, Color.TRANSPARENT, Shader.TileMode.CLAMP)
    }
    private var time = 0f
    private val timeline = ValueAnimator.ofFloat(0f, 1500f).apply {
        duration = 1500
        interpolator = LinearInterpolator()
        addUpdateListener {
            time = it.animatedValue as Float
            alpha = 1f - phase(1280f, 1500f)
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
        setBackgroundColor(Color.rgb(3, 5, 10))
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
        val zoom = phase(0f, 430f)
        val orbit = phase(290f, 730f)
        val reveal = phase(560f, 940f)
        val sign = phase(850f, 1110f)
        canvas.translate(width / 2f, height / 2f - 8f * dp)
        canvas.scale(dp, dp)
        canvas.drawCircle(0f, 0f, 155f, halo)
        ring.alpha = (170 * 4 * orbit * (1 - orbit)).toInt()
        canvas.drawArc(-30f, -30f, 30f, 30f, -90f + orbit * 250, orbit * 340, false, ring)
        val x = reveal * wordWidth / 2
        canvas.save()
        canvas.clipRect(x - 23f - reveal * wordWidth, -30f, x - 23f, 30f)
        title.alpha = (255 * reveal).toInt()
        canvas.drawText("Astra", x - 23f - wordWidth, 14f, title)
        canvas.restore()
        canvas.save()
        canvas.translate(x, 0f)
        val scale = 1f + 3.6f * (1 - zoom)
        canvas.scale(scale, scale)
        mark.alpha = (255 * phase(0f, 230f)).toInt()
        mark.draw(canvas)
        canvas.restore()
        credit.alpha = (255 * sign).toInt()
        canvas.drawText("MADE BY TSP", 0f, 48f - 6f * sign, credit)
    }
}
