package com.pockethome

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import kotlin.math.PI
import kotlin.math.sin

/**
 * Fundo animado com ondas, no estilo do XMB do PS3/PSP: faixas translúcidas que fluem devagar
 * pela tela, com uma linha mais clara no topo de cada uma.
 *
 * Feito para ser leve:
 * - só 3 faixas + 2 linhas, ~1 ponto a cada 24 px de largura;
 * - 30 ou 60 quadros por segundo ([fps]), sempre alinhados à atualização da tela
 *   (a 120 Hz: 1 quadro a cada 4 ou a cada 2), sem tremidas;
 * - nada é alocado durante o desenho (caminhos e pincéis reaproveitados);
 * - só redesenha a si mesma, nunca pede novo layout;
 * - para quando [running] = false (launcher em segundo plano, economia de bateria...).
 */
class WavesView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {

    /** Uma onda: altura base, amplitude e espessura em fração da altura; frequência em ciclos na largura. */
    private class Wave(
        val base: Float, val amp: Float, val freq: Float, val speed: Float,
        val thick: Float, val fillAlpha: Int, val lineAlpha: Int, val phase: Float,
    )

    private val waves = arrayOf(
        Wave(0.58f, 0.07f, 0.9f, 0.16f, 0.10f, 0x2A, 0x9A, 0f),
        Wave(0.63f, 0.05f, 1.3f, -0.11f, 0.07f, 0x22, 0x80, 1.7f),
        Wave(0.68f, 0.06f, 0.7f, 0.08f, 0.13f, 0x1A, 0x60, 3.1f),
    )
    /** Linhas finas soltas (sem faixa), como os "fios" do XMB. */
    private val lines = arrayOf(
        Wave(0.55f, 0.08f, 1.1f, 0.13f, 0f, 0, 0x70, 0.9f),
        Wave(0.72f, 0.05f, 1.6f, -0.09f, 0f, 0, 0x50, 2.4f),
    )

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = resources.displayMetrics.density * 1.4f
        strokeCap = Paint.Cap.ROUND
    }
    private val area = Path()
    private val edge = Path()
    private var xs = FloatArray(0)

    /** Cor das ondas (normalmente a cor de destaque clareada). Trocas de cor são suaves. */
    var color: Int = Color.WHITE
        set(v) { if (field != v) { field = v; animateColor(v) } }

    /** Cor sendo desenhada agora (vai até [color] numa transição). */
    private var drawColor = Color.WHITE

    private fun animateColor(target: Int) {
        colorAnim?.cancel()
        if (height == 0 || !running) { drawColor = target; buildShader(); invalidate(); return }
        colorAnim = android.animation.ValueAnimator.ofArgb(drawColor, target).apply {
            duration = 600
            addUpdateListener { drawColor = it.animatedValue as Int; buildShader() }
            start()
        }
    }
    private var colorAnim: android.animation.ValueAnimator? = null

    /** Tempo "virtual" da animação: avança mais rápido durante um impulso. */
    private var t = 0f
    private var lastFrame = 0L
    private var boost = 0f

    /** Impulso: as ondas aceleram por um instante (ao trocar de aba). */
    fun pulse(strength: Float = 1f) {
        boost = (boost + 3.5f * strength).coerceAtMost(5f)
        if (!running) invalidate()
    }

    /** Animando ou parada (quadro estático). */
    var running = false
        set(v) { if (field != v) { field = v; if (v) invalidate() } }

    /** Velocidade (1 = normal). */
    var speed = 1f

    /** Intensidade (opacidade das faixas e linhas; 1 = normal). Parada, redesenha uma vez. */
    var intensity = 1f
        set(v) { if (field != v) { field = v; invalidate() } }

    /** Quadros por segundo da animação: 30 (padrão, econômico) ou 60 (mais suave). */
    var fps = 30
        set(v) { field = v.coerceIn(15, 120) }

    private var lastDrawNs = 0L
    private var ticking = false
    private val ticker = android.view.Choreographer.FrameCallback { frameNs -> tick(frameNs) }

    /** A cada atualização da tela: desenha só quando já passou o intervalo do [fps] escolhido. */
    private fun tick(frameNs: Long) {
        ticking = false
        if (!isAttachedToWindow || !(running || boost > 0f)) return
        val interval = 1_000_000_000L / fps
        // Margem de 2 ms: as atualizações da tela variam um pouco e não devem pular quadros.
        if (frameNs - lastDrawNs >= interval - 2_000_000L) { lastDrawNs = frameNs; invalidate() }
        else scheduleTick()
    }

    private fun scheduleTick() {
        if (ticking) return
        ticking = true
        android.view.Choreographer.getInstance().postFrameCallback(ticker)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        android.view.Choreographer.getInstance().removeFrameCallback(ticker)
        ticking = false
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val step = 24f * resources.displayMetrics.density / 2.3f
        val n = (w / step).toInt().coerceAtLeast(8) + 1
        xs = FloatArray(n) { it * w / (n - 1).toFloat() }
        buildShader()
    }

    /** Faixas com degradê vertical: mais fortes no meio da tela, somem nas bordas. */
    private fun buildShader() {
        if (height == 0) return
        val c = drawColor
        fun a(alpha: Int) = Color.argb(alpha, Color.red(c), Color.green(c), Color.blue(c))
        fill.shader = LinearGradient(0f, height * 0.35f, 0f, height.toFloat(),
            intArrayOf(a(0), a(0xFF), a(0xFF), a(0)), floatArrayOf(0f, 0.35f, 0.7f, 1f), Shader.TileMode.CLAMP)
    }

    private fun y(w: Wave, x: Float, width: Float, t: Float, offset: Float): Float {
        val h = height.toFloat()
        // Amplitude pelo menor lado e comprimento de onda pelo maior: as ondas têm a mesma forma
        // em pé e deitado (antes, em pé, ficavam altas e pontudas).
        val unit = minOf(width, h)
        val k = (2 * PI * w.freq / maxOf(width, h)).toFloat()
        // Duas senoides somadas deixam o movimento orgânico (não repetitivo).
        return h * w.base + offset +
            unit * w.amp * sin(k * x + t * w.speed * 6f + w.phase) +
            unit * w.amp * 0.35f * sin(k * 2.3f * x - t * w.speed * 4f + w.phase * 2f)
    }

    override fun onDraw(canvas: Canvas) {
        if (xs.isEmpty()) return
        val width = width.toFloat()
        // Avança o tempo conforme o relógio, com o impulso decaindo aos poucos.
        val now = android.view.animation.AnimationUtils.currentAnimationTimeMillis()
        val dt = if (lastFrame == 0L) 0f else ((now - lastFrame) / 1000f).coerceAtMost(0.1f)
        lastFrame = now
        t += dt * speed * (1f + boost)
        boost = (boost - dt * 4f).coerceAtLeast(0f)
        val h = height.toFloat()

        for (w in waves) {
            area.reset(); edge.reset()
            // borda de cima
            for (i in xs.indices) {
                val yy = y(w, xs[i], width, t, 0f)
                if (i == 0) { area.moveTo(xs[i], yy); edge.moveTo(xs[i], yy) } else { area.lineTo(xs[i], yy); edge.lineTo(xs[i], yy) }
            }
            // borda de baixo (espessura que "respira"), de volta
            for (i in xs.indices.reversed()) {
                val x = xs[i]
                val th = minOf(width, h) * w.thick * (0.65f + 0.35f * sin(x / maxOf(width, h) * 5f + t * 0.5f + w.phase))
                area.lineTo(x, y(w, x, width, t, th))
            }
            area.close()
            fill.alpha = (w.fillAlpha * intensity).toInt().coerceIn(0, 255)
            canvas.drawPath(area, fill)
            stroke.color = Color.argb((w.lineAlpha * intensity).toInt().coerceIn(0, 255), Color.red(drawColor), Color.green(drawColor), Color.blue(drawColor))
            canvas.drawPath(edge, stroke)
        }
        for (w in lines) {
            edge.reset()
            for (i in xs.indices) {
                val yy = y(w, xs[i], width, t, 0f)
                if (i == 0) edge.moveTo(xs[i], yy) else edge.lineTo(xs[i], yy)
            }
            stroke.color = Color.argb((w.lineAlpha * intensity).toInt().coerceIn(0, 255), Color.red(drawColor), Color.green(drawColor), Color.blue(drawColor))
            canvas.drawPath(edge, stroke)
        }

        if (running || boost > 0f) scheduleTick()
        else lastFrame = 0L
    }
}
