package com.pockethome

import android.content.Context
import android.os.Build
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.GridView
import kotlin.math.abs

/**
 * GridView que decide colunas e tamanho dos ícones DENTRO da medição, já com a largura nova.
 *
 * Ao girar a tela o Android mede duas vezes: primeiro sem descontar as barras do sistema
 * (largura "provisória") e depois com elas. Montar a grade nas duas custava dois relayouts
 * completos (o segundo aparecia no diagnóstico como quadro de 50–75 ms em "layout").
 * Agora a largura esperada é calculada pelas métricas da janela; a medição provisória é
 * ignorada e a grade só é montada uma vez, com a largura certa.
 */
class AutoGridView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyle: Int = android.R.attr.gridViewStyle,
) : GridView(context, attrs, defStyle) {

    /** Recebe (largura útil, altura útil, é retrato?) e aplica colunas/ícones antes de a grade se medir. */
    var onSpec: ((width: Int, height: Int, portrait: Boolean) -> Unit)? = null
    private var lastHeight = 0
    internal var onFirstIconsDrawn: (() -> Unit)? = null

    override fun dispatchDraw(canvas: android.graphics.Canvas) {
        super.dispatchDraw(canvas)
        val callback = onFirstIconsDrawn ?: return
        val icon = getChildAt(0)?.findViewById<android.widget.ImageView>(R.id.icon)
        if (icon?.drawable is android.graphics.drawable.BitmapDrawable &&
            (adapter as? AppAdapter)?.itemOrNull(firstVisiblePosition) != null) {
            onFirstIconsDrawn = null
            callback()
        }
    }

    /** Deslizar o dedo para o lado: +1 = próxima aba (dedo para a esquerda), -1 = anterior. */
    var onSwipe: ((direction: Int) -> Unit)? = null

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val minFling = ViewConfiguration.get(context).scaledMinimumFlingVelocity * 4
    private var downX = 0f
    private var downY = 0f
    private var horizontal = false
    private var velocity: VelocityTracker? = null

    /**
     * Gesto lateral: se o dedo anda mais para o lado do que para cima/baixo, a rolagem e o toque
     * no app são cancelados e a grade acompanha o dedo; ao soltar, troca de aba ou volta ao lugar.
     * A rolagem vertical continua normal.
     */
    /**
     * Ao receber o foco, mantém o app que já estava selecionado. Sem isso o GridView escolhe o
     * item "mais perto" da view que tinha o foco antes (a barra de abas inteira), e por um
     * instante destacava outro app (ex.: o último da primeira fileira).
     */
    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: android.graphics.Rect?) {
        super.onFocusChanged(gainFocus, direction, null)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (onSwipe == null) return super.dispatchTouchEvent(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x; downY = ev.y; horizontal = false
                velocity?.recycle(); velocity = VelocityTracker.obtain()
                velocity?.addMovement(ev)
                animate().cancel()
            }
            MotionEvent.ACTION_MOVE -> {
                velocity?.addMovement(ev)
                val dx = ev.x - downX
                val dy = ev.y - downY
                if (!horizontal && abs(dx) > touchSlop * 2 && abs(dx) > abs(dy) * 1.5f) {
                    horizontal = true
                    // Cancela o que a grade estava fazendo (toque no app, rolagem).
                    val cancel = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
                    super.dispatchTouchEvent(cancel)
                    cancel.recycle()
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                if (horizontal) {
                    translationX = dx * 0.35f
                    alpha = (1f - abs(dx) / width.coerceAtLeast(1) * 0.8f).coerceIn(0.4f, 1f)
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (horizontal) {
                    velocity?.addMovement(ev)
                    velocity?.computeCurrentVelocity(1000)
                    val vx = velocity?.xVelocity ?: 0f
                    val dx = ev.x - downX
                    velocity?.recycle(); velocity = null
                    horizontal = false
                    val far = abs(dx) > width * 0.2f
                    val fast = abs(vx) > minFling && (vx < 0) == (dx < 0)
                    if (ev.actionMasked == MotionEvent.ACTION_UP && (far || fast)) {
                        performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
                        onSwipe?.invoke(if (dx < 0) 1 else -1)
                    } else {
                        animate().translationX(0f).alpha(1f).setDuration(160).start()
                    }
                    return true
                }
                velocity?.recycle(); velocity = null
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    /** Quantas medições provisórias foram ignoradas (para o diagnóstico). */
    var skippedPasses = 0
        private set

    private var lastWidth = -1
    private var lastPortrait: Boolean? = null
    private var pending: Runnable? = null

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val full = View.MeasureSpec.getSize(widthMeasureSpec)
        val width = full - paddingLeft - paddingRight
        val portrait = View.MeasureSpec.getSize(heightMeasureSpec) > full
        lastHeight = View.MeasureSpec.getSize(heightMeasureSpec) - paddingTop - paddingBottom
        if (width > 0 && (width != lastWidth || portrait != lastPortrait)) {
            val expected = expectedWidths()
            if (expected != null && expected.none { abs(it - full) <= 4 }) {
                // Medição provisória: espera a definitiva. Se ela não vier (janela dividida,
                // modo livre...), aplica esta mesmo depois de um instante.
                skippedPasses++
                schedule(width, portrait)
            } else {
                apply(width, portrait)
            }
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private fun apply(width: Int, portrait: Boolean) {
        pending?.let { removeCallbacks(it) }
        pending = null
        lastWidth = width
        lastPortrait = portrait
        onSpec?.invoke(width, lastHeight, portrait)
    }

    private fun schedule(width: Int, portrait: Boolean) {
        pending?.let { removeCallbacks(it) }
        val r = Runnable {
            pending = null
            if (width != lastWidth || portrait != lastPortrait) { apply(width, portrait); requestLayout() }
        }
        pending = r
        postDelayed(r, 150)
    }

    /**
     * Larguras possíveis para esta grade: janela menos as barras visíveis (com e sem o recorte
     * da câmera, que varia por aparelho) e o recuo dos pais.
     */
    private fun expectedWidths(): List<Int>? {
        if (Build.VERSION.SDK_INT < 30) return null
        val wm = context.getSystemService(WindowManager::class.java) ?: return null
        val metrics = wm.currentWindowMetrics
        val withCutout = metrics.windowInsets.getInsets(
            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
        )
        val barsOnly = metrics.windowInsets.getInsets(WindowInsets.Type.systemBars())
        var extra = 0
        var p = parent as? View
        while (p != null) {
            extra += p.paddingLeft + p.paddingRight
            p = p.parent as? View
        }
        // O recuo das barras já entra pelos pais (fitsSystemWindows); desconta só uma vez.
        val parentsWithoutInsets = (extra - lastAppliedInsets()).coerceAtLeast(0)
        val w = metrics.bounds.width() - parentsWithoutInsets
        return listOf(w - withCutout.left - withCutout.right, w - barsOnly.left - barsOnly.right)
    }

    /** Recuo que o pai com fitsSystemWindows aplicou na última vez (está somado em [expectedWidths]). */
    private fun lastAppliedInsets(): Int {
        var p = parent as? View
        while (p != null) {
            if (p.fitsSystemWindows) return p.paddingLeft + p.paddingRight
            p = p.parent as? View
        }
        return 0
    }

    /** Força recalcular (mudou tamanho do ícone, colunas escolhidas...). */
    fun recomputeSpec() {
        lastWidth = -1
        requestLayout()
    }
}
