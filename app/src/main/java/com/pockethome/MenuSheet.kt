package com.pockethome

import android.app.Activity
import android.app.Dialog
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Painel de menu próprio do PocketHome (substitui os diálogos cinzas do Android).
 * Cartão escuro arredondado, item focado destacado na cor de destaque, navegação total pelo controle.
 */
class MenuSheet(private val activity: Activity, private val prefs: Prefs) {

    /** Uma linha do menu. */
    class Row(
        val text: String,
        var value: String? = null,
        /** null = sem marcador; true/false = marcador de seleção (escolha única ou várias). */
        var checked: Boolean? = null,
        /** Linha que abre outro menu (mostra uma seta). */
        val submenu: Boolean = false,
        /** Se false, o menu continua aberto após o clique (para ligar/desligar opções). */
        val closeOnClick: Boolean = true,
        val danger: Boolean = false,
        /** Ícone pequeno à esquerda (drawable). */
        val icon: Int? = null,
        /** Título de seção (não é clicável). */
        val header: Boolean = false,
        /** Opção liga/desliga: mostra um interruptor (null = não é interruptor). */
        var toggle: Boolean? = null,
        /** Prévia de cor no lugar do ícone: 1 cor = bolinha; 2 = degradê; 3 = degradê + ponto de destaque. */
        val swatch: IntArray? = null,
        /**
         * A ação abre o próximo menu depois (ex.: relatório calculado em segundo plano): a janela
         * continua aberta e o menu seguinte ainda volta para este com B.
         */
        val async: Boolean = false,
        val action: (Handle) -> Unit = {},
    )

    /** Permite atualizar a linha sem fechar o menu. */
    inner class Handle(
        private val row: Row, private val valueView: TextView, private val checkView: ImageView,
        private val switch: SwitchView?,
    ) {
        fun setValue(v: String) { row.value = v; valueView.text = v; valueView.visibility = View.VISIBLE }
        fun setChecked(c: Boolean) { row.checked = c; styleCheck(checkView, c) }
        fun setToggle(on: Boolean) { row.toggle = on; switch?.setChecked(on, animate = prefs.animations) }
    }

    /** O que foi mostrado por último, para refazer o menu ao girar a tela. */
    private class Shown(
        val title: String, val rows: List<Row>, val subtitle: String?, val footer: Row?,
        val extra: View?, val onCancel: (() -> Unit)?, val grid: Boolean, val reopen: ((Int) -> Unit)?,
        val compactSettings: Boolean,
    )
    private var shown: Shown? = null
    private var shownViews: List<View> = emptyList()

    // ---------------------------------------------------------------- Voltar ao menu anterior
    /** Um menu anterior: como reabri-lo e em qual item estava o foco. */
    private class Entry(val reopen: (Int) -> Unit, val focus: Int)
    private val backStack = MenuHistory<Entry>()
    private var navFrom: Entry? = null
    /** Origem de uma ação [Row.async] ainda em andamento: vira o "voltar" do menu que ela abrir. */
    private var pendingNav: Entry? = null
    private var pendingResult: Any? = null

    /** Resultado de relatório só abre janela se a ação que o pediu ainda estiver ativa. */
    fun <T> guardAsyncResult(deliver: (T) -> Unit): (T) -> Unit {
        val request = pendingResult
        return { result ->
            if (request != null && pendingResult === request && current?.isShowing == true) deliver(result)
        }
    }
    private var backing = false
    private var shownThisAction = false
    private var reopenCurrent: ((Int) -> Unit)? = null

    /**
     * Volta ao menu anterior (B/Voltar, ou "Cancelar"/"Voltar" nos submenus).
     * Sem menu anterior, fecha.
     */
    fun back() {
        val e = backStack.pop() ?: run { dismiss(); return }
        backing = true
        try { e.reopen(e.focus) } finally { backing = false }
    }

    /** Clique numa opção: guarda este menu no histórico, caso a opção abra outro menu. */
    private fun onRowClick(row: Row, handle: Handle) {
        val idx = shown?.rows?.indexOf(row) ?: 0
        navFrom = reopenCurrent?.let { Entry(it, idx.coerceAtLeast(0)) }
        shownThisAction = false
        pendingResult = if (row.async) Any() else null
        // A janela só fecha depois da ação, e só se ela não abriu outro menu: ir de um menu para
        // outro troca o conteúdo da mesma janela (fechar e abrir outra fazia a tela piscar escuro).
        row.action(handle)
        navFrom = null
        // A opção não abriu outro menu: se vai abrir depois, espera com a janela aberta;
        // senão (ex.: abriu um app), fecha e esquece o histórico.
        if (row.async && !shownThisAction) pendingNav = reopenCurrent?.let { Entry(it, idx.coerceAtLeast(0)) }
        else if (row.closeOnClick && !shownThisAction) { closeDialog(); backStack.clear() }
    }

    private fun reshow(s: Shown, focus: Int) {
        (s.extra?.parent as? ViewGroup)?.removeView(s.extra)
        show(s.title, s.rows, focus, s.subtitle, s.footer, s.extra, s.onCancel, s.grid, reopen = s.reopen,
            compactSettings = s.compactSettings)
    }

    /**
     * Girou a tela com um menu aberto: refaz o menu no tamanho novo, com o foco no mesmo item
     * (antes o menu simplesmente fechava).
     */
    fun relayout() {
        val d = current ?: return
        val s = shown ?: return
        if (!d.isShowing) return
        val focused = shownViews.indexOfFirst { it.hasFocus() }.coerceAtLeast(0)
        val header = shownHeaderFocus?.capture(d.currentFocus)
        val editor = (d.currentFocus as? EditText)?.takeIf { s.extra != null }
        val selection = editor?.let { it.selectionStart to it.selectionEnd }
        val imeWasVisible = editor != null && Build.VERSION.SDK_INT >= 30 &&
            d.window?.decorView?.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true
        (s.extra?.parent as? ViewGroup)?.removeView(s.extra)
        val keep = navFrom
        val keepPending = pendingNav
        val keepResult = pendingResult
        navFrom = null; pendingNav = null
        show(s.title, s.rows, focused, s.subtitle, s.footer, s.extra, s.onCancel, s.grid, animate = false,
            reopen = s.reopen, compactSettings = s.compactSettings, preserveEditor = editor != null)
        header?.let { shownHeaderFocus?.restore(it) }
        if (editor != null && selection != null) {
            editor.requestFocus()
            if (selection.first >= 0 && selection.second >= 0) editor.setSelection(selection.first, selection.second)
            if (imeWasVisible) editor.post {
                if (current === d && editor.isFocused) {
                    activity.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                        ?.showSoftInput(editor, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
                }
            }
        }
        navFrom = keep; pendingNav = keepPending; pendingResult = keepResult
    }

    private var shownHeaderFocus: HeaderFocus? = null
    private var current: Dialog? = null

    private var measureFrames = false

    internal fun observeFrames(enabled: Boolean) {
        measureFrames = enabled
        if (!enabled) {
            Diag.stopFrameMetrics(menu = true)
            return
        }
        current?.window?.let { Diag.startFrameMetrics(activity, it, menu = true) }
    }

    /**
     * Janela do menu. Toda forma de "cancelar" (B, Voltar, gesto de voltar, tocar fora) passa
     * por [cancel]: com menu anterior, volta para ele na mesma janela (sem fechar e reabrir,
     * o que fazia a tela piscar escuro); sem menu anterior, fecha.
     */
    private inner class SheetDialog : Dialog(activity, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar) {
        override fun cancel() {
            if (current === this && backStack.hasPrevious) back() else super.cancel()
        }

        private var closing = false
        /** Cartão do menu mostrado agora (a janela ocupa a tela; o cartão fica no centro dela). */
        var card: View? = null

        /** Fechar também tem animação: o cartão encolhe e some (o inverso de abrir). */
        override fun dismiss() {
            val card = card
            if (closing || card == null || !isShowing || !prefs.animations ||
                activity.isFinishing || activity.isDestroyed) { super.dismiss(); return }
            closing = true
            card.animate().cancel()
            card.animate().alpha(0f).scaleX(ZOOM_FROM).scaleY(ZOOM_FROM).setDuration(CLOSE_MS)
                .setInterpolator(android.view.animation.AccelerateInterpolator(1.5f)).withLayer()
                .withEndAction { super@SheetDialog.dismiss() }.start()
        }
    }
    private val accent get() = prefs.accent.color

    /** Fecha o menu e esquece o histórico (Home, girar fora de menu, etc.). */
    fun dismiss() {
        closeDialog()
        backStack.clear()
        navFrom = null
    }

    private fun closeDialog() {
        current?.setOnCancelListener(null)
        current?.dismiss()
        current = null
        shown = null
        shownHeaderFocus = null
        pendingNav = null
        pendingResult = null
    }

    fun show(
        title: String,
        rows: List<Row>,
        focus: Int = 0,
        subtitle: String? = null,
        footer: Row? = null,
        extra: View? = null,
        onCancel: (() -> Unit)? = null,
        /** Mostra as opções como cartões em grade (Personalizar, menu principal, temas). */
        grid: Boolean = false,
        animate: Boolean = true,
        /** Como refazer este menu (com o foco num item) ao voltar para ele; sem isso, reaproveita o mesmo. */
        reopen: ((Int) -> Unit)? = null,
        /** Atualiza o menu atual no lugar (ex.: uma opção mostrou/escondeu outras): não cria "voltar". */
        replace: Boolean = false,
        /** Painel principal e Personalizar podem compactar o layout em paisagem. */
        compactSettings: Boolean = false,
        focusFromController: Boolean = false,
        preserveEditor: Boolean = false,
    ): Dialog {
        val previous = if (!backing && !replace) navFrom ?: pendingNav else null
        val canGoBack = backStack.hasPrevious || previous != null
        val metrics = activity.resources.displayMetrics
        val availableWidth = (metrics.widthPixels - dp(48)).coerceAtLeast(1)
        val config = activity.resources.configuration
        val compact = compactSettings && grid && config.orientation == Configuration.ORIENTATION_LANDSCAPE &&
            config.fontScale <= 1.15f && availableWidth >= dp(640)
        val width = minOf(availableWidth, dp(if (compact) 660 else if (grid) 700 else 440))
        val list = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val rowViews: List<View> = if (grid) buildGrid(rows, list, width, compact)
            else rows.map { row -> buildRow(row).also(list::addView) }

        val scroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            isFillViewport = false
            addView(list)
        }

        val footerView = footer?.let(::buildRow)
        val headerButtons = ArrayList<Button>(2)
        val firstRowItem = rowViews.firstOrNull { it.isFocusable }
        val entryViews = when {
            firstRowItem == null -> listOfNotNull(footerView)
            grid -> rowViews.filter { it.isFocusable && it.parent === firstRowItem.parent }
            else -> listOf(firstRowItem)
        }
        val headerFocus = HeaderFocus(headerButtons, entryViews)

        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
            // Cartão nas cores do tema da tela inicial (um pouco mais claro, para destacar do fundo).
            val bg = prefs.background
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(lighten(bg.top, 0.07f), lighten(bg.bottom, 0.05f))).apply {
                cornerRadius = dp(28).toFloat()
                alpha = 0xF7
                setStroke(dp(1), Color.argb(0x40, Color.red(accent), Color.green(accent), Color.blue(accent)))
            }
            addView(header(title, subtitle, headerButtons, if (canGoBack) ::back else null) {
                dismiss()
                onCancel?.invoke()
            })
            extra?.let { addView(it) }
            addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            footerView?.let { view ->
                addView(View(activity).apply { setBackgroundColor(0x1FFFFFFF) },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                        setMargins(dp(12), dp(6), dp(12), dp(6))
                    })
                addView(view)
            }
        }

        // Preserva o ScrollView quando a janela segura não comporta todos os cartões.
        val maxH = (metrics.heightPixels * if (compact) 0.74f else 0.8f).toInt()
        card.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(maxH, View.MeasureSpec.AT_MOST),
        )
        val height = minOf(card.measuredHeight, maxH)

        // Já há um menu aberto: troca só o conteúdo da mesma janela (sem piscar).
        val reuse = current?.takeIf { it.isShowing && !activity.isFinishing && !activity.isDestroyed }
        // Atualização no lugar (uma opção mostrou/escondeu outras): o cartão mantém a posição do
        // topo em vez de se recentralizar (antes ele "pulava" para cima e para baixo).
        val prevCard = (reuse as? SheetDialog)?.card
        val prevHost = prevCard?.parent as? View
        val anchorTop = if (replace && prevCard != null && prevHost != null && prevCard.isLaidOut) {
            val top = prevCard.top - prevHost.paddingTop
            val available = prevHost.height - prevHost.paddingTop - prevHost.paddingBottom
            if (top >= 0 && top + height <= available) top else -1
        } else -1
        if (reuse == null) closeDialog()
        pressedHere.clear()
        previous?.let { backStack.push(it) }
        navFrom = null
        pendingNav = null
        pendingResult = null
        shownThisAction = true
        val now = Shown(title, rows, subtitle, footer, extra, onCancel, grid, reopen, compactSettings)
        shown = now
        shownViews = rowViews
        shownHeaderFocus = headerFocus
        reopenCurrent = reopen ?: { f -> reshow(now, f) }
        val dialog = (reuse ?: SheetDialog()) as SheetDialog
        if (reuse != null && !preserveEditor) {
            // Vindo de um campo de texto (renomear), o teclado não deve ficar aberto.
            reuse.window?.let { w ->
                activity.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                    ?.hideSoftInputFromWindow(w.decorView.windowToken, 0)
                w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_UNSPECIFIED)
            }
        }
        // A janela ocupa a tela toda e o cartão fica sempre no centro dela. Antes a janela tinha
        // o tamanho do menu e mudava a cada troca: o menu novo parecia vir de outra direção.
        card.isClickable = true // toque no cartão (fora das opções) não fecha o menu
        card.focusable = View.NOT_FOCUSABLE
        val host = FrameLayout(activity).apply {
            focusable = View.NOT_FOCUSABLE
            setOnClickListener { dialog.cancel() } // tocar fora do cartão: volta / fecha
            // O fundo do host cobre a janela inteira, inclusive o recuo das barras.
            // O mesmo véu translúcido deixa o gradiente do tema contínuo de ponta a ponta.
            setBackgroundColor(MENU_SCRIM)
            applyMenuInsets()
            addView(card, FrameLayout.LayoutParams(width, height, Gravity.CENTER).apply {
                if (anchorTop >= 0) { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; topMargin = anchorTop }
            })
        }
        dialog.card = card
        dialog.setContentView(host)
        dialog.window?.apply {
            // Sem a animação padrão de janela: ela deixava o menu anterior "fantasma" na tela
            // por um instante ao ir de um menu para outro. A entrada é feita pelo próprio cartão.
            setWindowAnimations(0)
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            if (reuse == null) {
                useTransparentSystemBars()
                // Dialog é uma janela flutuante. No Android 11+, desativar apenas
                // decorFits não tira os recuos aplicados à própria janela pelo WindowManager.
                // O host desenha de ponta a ponta; applyMenuInsets protege só o cartão.
                if (Build.VERSION.SDK_INT >= 30) {
                    attributes = attributes.apply {
                        setFitInsetsTypes(0)
                        setFitInsetsSides(0)
                    }
                }
                // Uma única camada escurece o fundo para não sombrear duas vezes.
                clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            }
        }
        // B/Voltar: menu anterior, se houver; senão fecha (e roda o onCancel, se houver).
        dialog.setOnCancelListener {
            current = null
            pendingResult = null
            if (backStack.hasPrevious) back() else onCancel?.invoke()
        }
        dialog.setOnDismissListener {
            dialog.window?.let { Diag.stopFrameMetrics(menu = true, window = it) }
            if (current === dialog || current == null) Diag.menuOpen = false
        }
        dialog.setOnKeyListener { d, keyCode, event ->
            headerFocus.handle(dialog.currentFocus, event) || handleKey(d, keyCode, event)
        }
        // A tela pode ter fechado enquanto algo carregava em segundo plano: não abre o menu.
        if (reuse == null) {
            if (activity.isFinishing || activity.isDestroyed) return dialog
            try {
                dialog.show()
            } catch (e: android.view.WindowManager.BadTokenException) {
                Diag.error("Menu", "não abriu (tela fechada)", e)
                return dialog
            }
        }
        current = dialog
        Diag.menuOpen = true
        if (measureFrames) observeFrames(true)
        // Animação padrão de todo menu: zoom de 92% a 100%. Abrindo do zero, também surge do
        // transparente; trocando de menu (ir/voltar) o cartão não fica transparente, para a tela
        // não escurecer no meio da troca.
        if (animate && !replace && prefs.animations) {
            card.scaleX = ZOOM_FROM; card.scaleY = ZOOM_FROM
            if (reuse == null) card.alpha = 0f
            card.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(OPEN_MS)
                .setInterpolator(android.view.animation.DecelerateInterpolator(2f)).withLayer().start()
        }
        // Em tela cheia, abrir um menu fazia as barras do sistema reaparecerem.
        if (prefs.fullscreen && Build.VERSION.SDK_INT >= 30) dialog.window?.insetsController?.let { c ->
            c.systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            c.hide(android.view.WindowInsets.Type.systemBars())
        }

        // Foca a linha pedida (ou a próxima clicável, se for um título de seção).
        val target = (focus.coerceAtLeast(0) until rowViews.size).firstOrNull { !rows[it].header }
            ?: rowViews.indices.firstOrNull { !rows[it].header }
        if (extra != null) extra.requestFocus()
        else if (target == null) (footerView ?: headerButtons.first()).requestFocus()
        else rowViews[target].let { v ->
            // START pode abrir o menu quando a janela ainda está no modo de toque.
            if (focusFromController) v.requestFocusFromTouch() else v.requestFocus()
            scroll.post {
                // Posição do item dentro da lista (nos cartões em grade, soma a linha onde ele está).
                var y = 0
                var p: View? = v
                while (p != null && p !== list) { y += p.top; p = p.parent as? View }
                scroll.smoothScrollTo(0, (y - dp(48)).coerceAtLeast(0))
            }
        }
        return dialog
    }

    private fun FrameLayout.applyMenuInsets() {
        if (Build.VERSION.SDK_INT < 30) {
            fitsSystemWindows = true
            return
        }
        setOnApplyWindowInsetsListener { view, insets ->
            val safe = insets.getInsets(WindowInsets.Type.systemBars() or
                WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
            if (view.paddingLeft != safe.left || view.paddingTop != safe.top ||
                view.paddingRight != safe.right || view.paddingBottom != safe.bottom) {
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            }
            insets
        }
    }

    /** Campo de texto (para renomear apps). */
    fun input(title: String, initial: String, hint: String, onSave: (String) -> Unit) {
        val field = EditText(activity).apply {
            setText(initial)
            setSelectAllOnFocus(true)
            this.hint = hint
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_DONE
            setTextColor(Color.WHITE)
            setHintTextColor(0x80FFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(0x14FFFFFF)
                setStroke(dp(2), accent)
            }
        }
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(2), dp(12), dp(10))
            addView(field)
        }
        val save = { onSave(field.text.toString().trim()) }
        val dialog = show(
            title,
            listOf(Row(activity.getString(R.string.save)) { save() }, Row(activity.getString(R.string.cancel)) { back() }),
            extra = box,
        )
        field.setOnEditorActionListener { _, _, _ -> dismiss(); save(); true }
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
    }

    /** Texto longo rolável (registro de eventos, relatório), com ações embaixo. */
    fun text(title: String, content: String, rows: List<Row>, subtitle: String? = null) {
        val tv = TextView(activity).apply {
            text = content
            setTextColor(0xE6FFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(false)
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        val box = ScrollView(activity).apply {
            isFocusable = true
            background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(0x33000000) }
            addView(tv)
        }
        val wrap = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), 0, dp(10), dp(6))
            addView(box, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                (activity.resources.displayMetrics.heightPixels * 0.42f).toInt()))
        }
        show(title, rows, subtitle = subtitle, extra = wrap)
        box.post { box.fullScroll(View.FOCUS_DOWN) }
    }

    // ------------------------------------------------------------------ Construção

    private fun header(
        title: String, subtitle: String?, buttons: MutableList<Button>,
        onBack: (() -> Unit)?, onClose: () -> Unit,
    ) = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(4), dp(8), dp(6))
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(activity).apply {
                text = title
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            })
            if (onBack != null) {
                val back = headerButton(R.string.back, onBack)
                buttons.add(back)
                addView(back, headerButtonParams())
            }
            val close = headerButton(R.string.close, onClose)
            buttons.add(close)
            addView(close, headerButtonParams())
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        if (subtitle != null) addView(TextView(activity).apply {
            text = subtitle
            setTextColor(0x99FFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, dp(4), 0, 0)
        })
    }

    private fun headerButton(label: Int, onTap: () -> Unit) =
        Button(activity, null, android.R.attr.borderlessButtonStyle).apply {
            setText(label)
            isAllCaps = false
            setTextColor(Color.WHITE)
            isFocusable = true
            isFocusableInTouchMode = false
            background = tileBackground()
            setOnClickListener { onTap() }
        }

    private fun headerButtonParams() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)).apply {
        marginStart = dp(4)
    }

    /** Liga a primeira linha ao cabeçalho sem mudar a busca de foco nas outras linhas. */
    private class HeaderFocus(private val buttons: List<Button>, private val entryViews: List<View>) {
        private var returnView: View? = null

        fun capture(focus: View?): Pair<Int, Int>? {
            val button = buttons.indexOfFirst { it === focus }
            return if (button < 0) null else button to entryViews.indexOfFirst { it === returnView }
        }

        fun restore(state: Pair<Int, Int>) {
            returnView = entryViews.getOrNull(state.second)
            buttons.getOrNull(state.first)?.requestFocus()
        }

        fun handle(focus: View?, event: KeyEvent): Boolean {
            val key = event.keyCode
            val idx = buttons.indexOfFirst { it === focus }
            if (idx < 0) {
                if (key != KeyEvent.KEYCODE_DPAD_UP || !entryViews.any { it === focus }) return false
                if (event.action == KeyEvent.ACTION_DOWN) {
                    returnView = focus
                    buttons.first().requestFocus()
                }
                return true
            }

            val rtl = buttons[idx].layoutDirection == View.LAYOUT_DIRECTION_RTL
            val next = when (key) {
                KeyEvent.KEYCODE_DPAD_UP -> return true
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT ->
                    nextHeaderIndex(idx, buttons.size, key == KeyEvent.KEYCODE_DPAD_RIGHT, rtl)?.let(buttons::get)
                KeyEvent.KEYCODE_DPAD_DOWN -> returnView ?: entryViews.firstOrNull() ?: return false
                else -> return false // A, B, START e SELECT seguem o tratamento existente.
            }
            if (event.action == KeyEvent.ACTION_DOWN) next?.requestFocus()
            return true
        }
    }

    /** Cartões em colunas; títulos de seção ocupam a linha toda. Devolve uma view por item (na ordem). */
    private fun buildGrid(rows: List<Row>, into: LinearLayout, width: Int, compact: Boolean): List<View> {
        val widthDp = width / activity.resources.displayMetrics.density
        val cols = when { widthDp >= 640 -> 4; widthDp >= 460 -> 3; else -> 2 }
        val views = ArrayList<View>(rows.size)
        var line: LinearLayout? = null
        var used = 0
        // Linha incompleta: o espaço que sobra vem do weightSum (antes eram "espaços" de 1 px,
        // e a linha inteira ficava com 1 px de altura — os cartões sumiam no modo deitado).
        fun flush() { line = null; used = 0 }
        for (row in rows) {
            if (row.header) {
                flush()
                val h = buildRow(row)
                if (compact) h.setPadding(h.paddingLeft, dp(8), h.paddingRight, dp(3))
                into.addView(h); views += h
                continue
            }
            if (line == null) {
                line = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    weightSum = cols.toFloat()
                }
                into.addView(line)
            }
            val tile = buildTile(row, compact)
            line!!.addView(tile, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                setMargins(dp(3), dp(3), dp(3), dp(3))
            })
            views += tile
            if (++used == cols) flush()
        }
        flush()
        return views
    }

    /** Um cartão da grade: ícone (ou prévia de cor), título e valor atual. */
    private fun buildTile(row: Row, compact: Boolean): View {
        val iconView = ImageView(activity).apply {
            if (row.swatch != null) {
                background = swatchDrawable(row.swatch)
            } else row.icon?.let {
                setImageResource(it)
                // Ícone num selo arredondado na cor de destaque (mais organizado que o ícone solto).
                background = GradientDrawable().apply {
                    cornerRadius = dp(10).toFloat()
                    setColor(Color.argb(0x2E, Color.red(accent), Color.green(accent), Color.blue(accent)))
                }
                setPadding(dp(6), dp(6), dp(6), dp(6))
            }
            visibility = if (row.icon != null || row.swatch != null) View.VISIBLE else View.GONE
        }
        val checkView = ImageView(activity).apply {
            visibility = if (row.checked != null) View.VISIBLE else View.GONE
            row.checked?.let { styleCheck(this, it) }
        }
        val title = TextView(activity).apply {
            text = row.text
            setTextColor(if (row.danger) 0xFFFF8A80.toInt() else Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 2
        }
        val valueView = TextView(activity).apply {
            text = row.value.orEmpty()
            visibility = if (row.value != null) View.VISIBLE else View.GONE
            setTextColor(accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val switch = row.toggle?.let { on -> SwitchView(activity, accent).apply { setChecked(on, animate = false) } }
        if (switch != null) valueView.visibility = View.GONE
        val top = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val iconSize = dp(if (compact) 28 else 32)
            addView(iconView, LinearLayout.LayoutParams(iconSize, iconSize))
            addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f))
            addView(checkView, LinearLayout.LayoutParams(dp(22), dp(22)))
            switch?.let { addView(it) }
        }
        val tile = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            minimumHeight = dp(if (compact) 70 else 78)
            val vertical = dp(if (compact) 7 else 10)
            setPadding(dp(12), vertical, dp(10), vertical)
            isFocusable = true
            isClickable = true
            background = tileBackground()
            addView(top)
            addView(title, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(if (compact) 5 else 8)
            })
            addView(valueView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(2)
            })
        }
        val handle = Handle(row, valueView, checkView, switch)
        tile.setOnClickListener { onRowClick(row, handle) }
        return tile
    }

    private fun swatchDrawable(colors: IntArray) = GradientDrawable().apply {
        when (colors.size) {
            1 -> { shape = GradientDrawable.OVAL; setColor(colors[0]) }
            else -> {
                cornerRadius = dp(8).toFloat()
                orientation = GradientDrawable.Orientation.TL_BR
                this.colors = intArrayOf(colors[0], colors[1])
            }
        }
        setStroke(dp(2), if (colors.size >= 3) colors[2] else 0x40FFFFFF)
    }

    /** Cartão da grade: fundo sutil; com foco/toque, a cor de destaque. */
    private fun tileBackground(): StateListDrawable {
        fun shape(fill: Int, stroke: Int?) = GradientDrawable().apply {
            cornerRadius = dp(18).toFloat()
            setColor(fill)
            stroke?.let { setStroke(dp(2), it) }
        }
        fun tint(a: Int) = Color.argb(a, Color.red(accent), Color.green(accent), Color.blue(accent))
        return StateListDrawable().apply {
            setEnterFadeDuration(0)
            setExitFadeDuration(0)
            addState(intArrayOf(android.R.attr.state_pressed), shape(tint(0x55), accent))
            addState(intArrayOf(android.R.attr.state_focused), shape(tint(0x2E), accent))
            addState(intArrayOf(), shape(0x10FFFFFF, 0x14FFFFFF))
        }
    }

    private fun lighten(c: Int, amount: Float): Int = Color.rgb(
        (Color.red(c) + (255 - Color.red(c)) * amount).toInt(),
        (Color.green(c) + (255 - Color.green(c)) * amount).toInt(),
        (Color.blue(c) + (255 - Color.blue(c)) * amount).toInt(),
    )

    private fun buildRow(row: Row): View {
        if (row.header) return TextView(activity).apply {
            text = row.text.uppercase()
            setTextColor(accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            letterSpacing = 0.08f
            setPadding(dp(18), dp(14), dp(18), dp(4))
            isFocusable = false
        }
        val textView = TextView(activity).apply {
            text = row.text
            setTextColor(if (row.danger) 0xFFFF8A80.toInt() else Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            maxLines = 2
        }
        val valueView = TextView(activity).apply {
            text = row.value.orEmpty()
            visibility = if (row.value != null) View.VISIBLE else View.GONE
            setTextColor(accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            maxLines = 1
            setPadding(dp(12), 0, 0, 0)
        }
        val checkView = ImageView(activity).apply {
            visibility = if (row.checked != null) View.VISIBLE else View.GONE
            row.checked?.let { styleCheck(this, it) }
        }
        val iconView = ImageView(activity).apply {
            visibility = if (row.icon != null || row.swatch != null) View.VISIBLE else View.GONE
            if (row.swatch != null) background = swatchDrawable(row.swatch)
            else row.icon?.let { setImageResource(it) }
            alpha = if (row.swatch != null) 1f else 0.85f
        }
        val switch = row.toggle?.let { on -> SwitchView(activity, accent).apply { setChecked(on, animate = false) } }
        if (switch != null) valueView.visibility = View.GONE
        val arrow = ImageView(activity).apply {
            setImageResource(R.drawable.ic_chevron)
            alpha = 0.5f
            visibility = if (row.submenu) View.VISIBLE else View.GONE
        }
        val view = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            setPadding(dp(16), dp(6), dp(12), dp(6))
            isFocusable = true
            isClickable = true
            background = rowBackground()
            addView(checkView, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(14) })
            addView(iconView, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(16) })
            addView(textView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(valueView)
            addView(arrow, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginStart = dp(6) })
            switch?.let { addView(it) }
        }
        val handle = Handle(row, valueView, checkView, switch)
        view.setOnClickListener { onRowClick(row, handle) }
        return view
    }

    private fun styleCheck(view: ImageView, checked: Boolean) {
        view.setImageResource(if (checked) R.drawable.ic_check else 0)
        view.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            if (checked) setColor(accent) else setStroke(dp(2), 0x66FFFFFF)
        }
        view.setPadding(dp(3), dp(3), dp(3), dp(3))
    }

    private fun rowBackground(): StateListDrawable {
        fun shape(alpha: Int, stroke: Boolean) = GradientDrawable().apply {
            cornerRadius = dp(16).toFloat()
            setColor(Color.argb(alpha, Color.red(accent), Color.green(accent), Color.blue(accent)))
            if (stroke) setStroke(dp(2), accent)
        }
        return StateListDrawable().apply {
            setEnterFadeDuration(0)
            setExitFadeDuration(0)
            addState(intArrayOf(android.R.attr.state_pressed), shape(0x55, true))
            addState(intArrayOf(android.R.attr.state_focused), shape(0x2E, true))
            addState(intArrayOf(), ColorDrawable(Color.TRANSPARENT))
        }
    }

    /** Teclas cujo "apertar" aconteceu dentro deste menu (só essas valem ao soltar). */
    private val pressedHere = HashSet<Int>()

    /**
     * Confirmar/voltar seguem a opção A (Xbox) ou B (Nintendo).
     *
     * Correção: o menu abre no "apertar" do START/SELECT/X, e o "soltar" do mesmo botão
     * chegava ao menu já aberto e o fechava na hora. Agora uma ação só acontece ao soltar
     * se o botão também foi apertado com o menu aberto.
     */
    private fun handleKey(d: android.content.DialogInterface, keyCode: Int, event: KeyEvent): Boolean {
        val confirm = KeyEvent.KEYCODE_BUTTON_A
        val back = KeyEvent.KEYCODE_BUTTON_B
        val ours = keyCode == confirm || keyCode == back ||
            keyCode == KeyEvent.KEYCODE_BUTTON_START || keyCode == KeyEvent.KEYCODE_BUTTON_SELECT
        if (!ours) return false
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (event.repeatCount == 0) pressedHere += keyCode
            return true
        }
        if (event.action != KeyEvent.ACTION_UP || !pressedHere.remove(keyCode)) return true
        when (keyCode) {
            confirm -> (d as? Dialog)?.currentFocus?.performClick()
            // B: menu anterior na mesma janela; sem menu anterior, fecha (ver SheetDialog).
            back -> d.cancel()
            // START/SELECT: fecham o menu inteiro (abrem e fecham, como um botão de liga/desliga).
            else -> dismiss()
        }
        return true
    }

    private fun dp(v: Int) = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), activity.resources.displayMetrics
    ).toInt()

    companion object {
        private const val MENU_SCRIM = -0x67000000 // 60% de preto, sem faixa opaca.
        private const val ZOOM_FROM = 0.92f
        private const val OPEN_MS = 180L
        private const val CLOSE_MS = 110L
    }
}
