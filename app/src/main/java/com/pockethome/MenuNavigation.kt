package com.pockethome

/** Guarda a navegação sem depender da janela Android que apresenta o menu. */
internal class MenuHistory<T> {
    private val entries = ArrayDeque<T>()
    val hasPrevious: Boolean get() = entries.isNotEmpty()
    fun push(entry: T) { entries.addLast(entry) }
    fun pop(): T? = entries.removeLastOrNull()
    fun clear() = entries.clear()
}

/** Índice no cabeçalho, respeitando a direção do layout; bordas não fazem o foco escapar. */
internal fun nextHeaderIndex(index: Int, buttonCount: Int, toRight: Boolean, rtl: Boolean): Int? {
    val step = if (toRight != rtl) 1 else -1
    return (index + step).takeIf { it in 0 until buttonCount }
}
