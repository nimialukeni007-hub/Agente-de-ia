package dev.agente.phone

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Camada por cima de tudo (não recebe toques): cursor que desliza até ao alvo,
 * onda no toque, brilho suave nas margens e uma etiqueta com o que o agente está a fazer.
 */
class AgentHud(ctx: Context) : View(ctx) {

    private val d = resources.displayMetrics.density
    private val accent = 0xFFE8743B.toInt()

    private var placed = false
    private var curX = 0f
    private var curY = 0f
    private var ripple = 1f // 1 = parado
    private var pulse = 0f
    private var label = ""

    private val loc = IntArray(2)
    private val cursorPath = Path()
    private var glide: ValueAnimator? = null
    private var pulseAnim: ValueAnimator? = null

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF111111.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 1.1f
        strokeJoin = Paint.Join.ROUND
    }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * d
        color = accent
    }
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = accent
    }
    private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * d
        color = accent
    }
    private val pill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xE61C1C1E.toInt()
    }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accent
    }
    private val txt = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 13f, resources.displayMetrics)
    }

    init {
        // Seta clássica de rato (unidades de desenho, escaladas no onDraw)
        cursorPath.moveTo(0f, 0f)
        cursorPath.lineTo(0f, 17f)
        cursorPath.lineTo(4.3f, 13.2f)
        cursorPath.lineTo(7f, 19.5f)
        cursorPath.lineTo(9.6f, 18.4f)
        cursorPath.lineTo(6.9f, 12.3f)
        cursorPath.lineTo(12.5f, 12.3f)
        cursorPath.close()
    }

    /** Move o cursor até (x, y) em coordenadas do ecrã, com uma curva suave. */
    fun glideTo(x: Float, y: Float, ms: Long, onEnd: () -> Unit) {
        glide?.cancel()
        if (!placed) {
            curX = width / 2f
            curY = height.toFloat()
            placed = true
        }
        val x0 = curX
        val y0 = curY
        val dist = hypot(x - x0, y - y0)
        val nx = if (dist == 0f) 0f else -(y - y0) / dist
        val ny = if (dist == 0f) 0f else (x - x0) / dist
        val bend = dist * 0.12f
        val mx = (x0 + x) / 2f + nx * bend
        val my = (y0 + y) / 2f + ny * bend
        val a = ValueAnimator.ofFloat(0f, 1f)
        a.duration = ms
        a.interpolator = AccelerateDecelerateInterpolator()
        a.addUpdateListener {
            val t = it.animatedValue as Float
            val u = 1f - t
            curX = u * u * x0 + 2f * u * t * mx + t * t * x
            curY = u * u * y0 + 2f * u * t * my + t * t * y
            invalidate()
        }
        a.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                onEnd()
            }
        })
        glide = a
        a.start()
    }

    /** Onda de toque no sítio onde o cursor está. */
    fun ripple() {
        val a = ValueAnimator.ofFloat(0f, 1f)
        a.duration = 480
        a.addUpdateListener {
            ripple = it.animatedValue as Float
            invalidate()
        }
        a.start()
    }

    fun setLabel(s: String) {
        label = s.replace("\n", " ").trim()
        invalidate()
    }

    fun shutdown() {
        glide?.cancel()
        pulseAnim?.cancel()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        val a = ValueAnimator.ofFloat(0f, 1f)
        a.duration = 1400
        a.repeatMode = ValueAnimator.REVERSE
        a.repeatCount = ValueAnimator.INFINITE
        a.addUpdateListener {
            pulse = it.animatedValue as Float
            invalidate()
        }
        pulseAnim = a
        a.start()
    }

    override fun onDetachedFromWindow() {
        pulseAnim?.cancel()
        glide?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        getLocationOnScreen(loc)
        val w = width.toFloat()
        val h = height.toFloat()

        // Brilho suave nas margens (mostra que o agente está a trabalhar)
        border.alpha = (70 + 110 * pulse).toInt()
        c.drawRoundRect(RectF(2f * d, 2f * d, w - 2f * d, h - 2f * d), 30f * d, 30f * d, border)

        if (placed) {
            val px = curX - loc[0]
            val py = curY - loc[1]
            if (ripple < 1f) {
                ring.alpha = (200 * (1f - ripple)).toInt()
                halo.alpha = (70 * (1f - ripple)).toInt()
                val rr = (10f + 30f * ripple) * d
                c.drawCircle(px, py, rr, halo)
                c.drawCircle(px, py, rr, ring)
            }
            c.save()
            c.translate(px, py)
            val press = sin(PI * ripple.toDouble()).toFloat()
            val sc = 1.5f * d * (1f - 0.18f * press)
            c.scale(sc, sc)
            c.drawPath(cursorPath, fill)
            c.drawPath(cursorPath, edge)
            c.restore()
        }

        if (label.isNotEmpty()) drawPill(c, w)
    }

    private fun drawPill(c: Canvas, w: Float) {
        val pad = 44f * d
        val avail = w - 64f * d - pad
        val shown = TextUtils.ellipsize(label, txt, avail, TextUtils.TruncateAt.END).toString()
        val tw = txt.measureText(shown)
        val ph = 34f * d
        val pw = tw + pad
        val left = (w - pw) / 2f
        val top = 60f * d
        c.drawRoundRect(RectF(left, top, left + pw, top + ph), ph / 2f, ph / 2f, pill)
        c.drawCircle(left + 16f * d, top + ph / 2f, 4f * d, dot)
        val fm = txt.fontMetrics
        c.drawText(shown, left + 28f * d, top + ph / 2f - (fm.ascent + fm.descent) / 2f, txt)
    }
}
