package com.pockethome

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.widget.FrameLayout
import android.widget.TextView
import kotlin.math.abs

/**
 * Teste de botões: mostra na tela cada botão apertado (código, nome, aparelho) e o movimento
 * dos analógicos e gatilhos. Serve para descobrir como o RP6 (ou outro controle) envia cada botão.
 * Enquanto está aberto, os botões não fazem nada no launcher.
 * Para sair: tocar no painel ou segurar B por 2 segundos.
 */
class KeyTester(private val root: FrameLayout, private val onExit: () -> Unit) {

    private val ctx = root.context
    private val lines = ArrayDeque<String>()
    private val axisLast = HashMap<Int, Float>()
    private var view: TextView? = null
    val active get() = view != null

    private val AXES = listOf(
        MotionEvent.AXIS_X to "Analógico esq. X", MotionEvent.AXIS_Y to "Analógico esq. Y",
        MotionEvent.AXIS_Z to "Analógico dir. X", MotionEvent.AXIS_RZ to "Analógico dir. Y",
        MotionEvent.AXIS_HAT_X to "Direcional X", MotionEvent.AXIS_HAT_Y to "Direcional Y",
        MotionEvent.AXIS_LTRIGGER to "Gatilho L2", MotionEvent.AXIS_RTRIGGER to "Gatilho R2",
        MotionEvent.AXIS_BRAKE to "Freio (L2)", MotionEvent.AXIS_GAS to "Acelerador (R2)",
    )

    fun start() {
        if (view != null) return
        val d = ctx.resources.displayMetrics.density
        val tv = TextView(ctx).apply {
            setTextColor(0xFFB9F6CA.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.MONOSPACE
            setPadding((20 * d).toInt(), (16 * d).toInt(), (20 * d).toInt(), (16 * d).toInt())
            gravity = Gravity.BOTTOM
            background = GradientDrawable().apply { cornerRadius = 24 * d; setColor(0xF0101318.toInt()) }
            setOnClickListener { stop() }
        }
        root.addView(tv, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            .apply { val m = (24 * d).toInt(); setMargins(m, m, m, m) })
        view = tv
        lines.clear(); axisLast.clear()
        render()
        Diag.log("Teste de botões", "aberto")
    }

    fun stop(reopen: Boolean = true) {
        view?.let { root.removeView(it) }
        view = null
        Diag.log("Teste de botões", "fechado")
        if (reopen) onExit()
    }

    /** Recebe todas as teclas enquanto ativo. Sempre consome (não deixa o launcher reagir). */
    fun onKey(e: KeyEvent): Boolean {
        if (e.keyCode == KeyEvent.KEYCODE_BUTTON_B && e.action == KeyEvent.ACTION_DOWN && e.eventTime - e.downTime > 2000) {
            stop(); return true
        }
        if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount > 0) return true
        val act = when (e.action) { KeyEvent.ACTION_DOWN -> "apertou"; KeyEvent.ACTION_UP -> "soltou"; else -> "?" }
        val name = KeyEvent.keyCodeToString(e.keyCode).removePrefix("KEYCODE_")
        val dev = e.device?.name ?: "?"
        add("$act  $name (${e.keyCode})  scan ${e.scanCode}  — $dev")
        if (e.action == KeyEvent.ACTION_DOWN) Diag.log("Botão", "$name (${e.keyCode}) scan ${e.scanCode} de $dev")
        return true
    }

    /** Analógicos, gatilhos e direcional por eixo. Mostra só mudanças relevantes. */
    fun onMotion(e: MotionEvent): Boolean {
        if (e.source and InputDevice.SOURCE_JOYSTICK != InputDevice.SOURCE_JOYSTICK &&
            e.source and InputDevice.SOURCE_GAMEPAD != InputDevice.SOURCE_GAMEPAD) return false
        for ((axis, label) in AXES) {
            val v = e.getAxisValue(axis)
            val last = axisLast[axis] ?: 0f
            if (abs(v - last) >= 0.25f || (v == 0f && last != 0f)) {
                axisLast[axis] = v
                add("eixo  $label = ${"%.2f".format(v)}")
            }
        }
        return true
    }

    private fun add(line: String) {
        lines.addLast(line)
        while (lines.size > 18) lines.removeFirst()
        render()
    }

    private fun render() {
        view?.text = buildString {
            appendLine("TESTE DE BOTÕES")
            appendLine("Aperte qualquer botão ou mexa os analógicos.")
            appendLine("Para sair: toque aqui ou segure B por 2 s.")
            appendLine()
            if (lines.isEmpty()) append("(esperando…)") else lines.forEach { appendLine(it) }
        }
        view?.setTextColor(if (lines.isEmpty()) Color.LTGRAY else 0xFFB9F6CA.toInt())
    }
}
