package io.github.crossbowcraft13.openvoice.screen

/** One element of an app's screen, copied out of Android's accessibility tree so that it can be tested. */
class UiNode<T>(
    val source: T,
    val kind: String = "",
    val label: String = "",
    val clickable: Boolean = false,
    val editable: Boolean = false,
    val scrollable: Boolean = false,
    val password: Boolean = false,
    val enabled: Boolean = true,
    /** Null when it cannot be switched on and off. */
    val checked: Boolean? = null,
    val selected: Boolean = false,
    val focused: Boolean = false,
    val children: List<UiNode<T>> = emptyList(),
)

/** Something on the screen the agent can refer to by [number]. */
class ScreenItem<T>(val number: Int, val node: UiNode<T>, val label: String) {
    override fun toString(): String {
        val role = when {
            node.password -> "password field"
            node.editable -> "text field"
            node.checked != null -> node.kind.ifEmpty { "switch" }
            node.scrollable && !node.clickable -> "scrollable area"
            node.clickable -> node.kind.ifEmpty { "button" }
            else -> "text"
        }
        val state = listOfNotNull(
            node.checked?.let { if (it) "on" else "off" },
            "selected".takeIf { node.selected },
            "typing here".takeIf { node.focused && node.editable },
            "disabled".takeIf { !node.enabled },
        )
        val text = label.ifEmpty { null }?.let { " \"$it\"" }.orEmpty()
        return "[$number] $role$text" + if (state.isEmpty()) "" else state.joinToString(", ", " (", ")")
    }
}

/** What an app shows, as a numbered list a language model can read. */
class ScreenContent<T>(val app: String, root: UiNode<T>?) {
    val items: List<ScreenItem<T>> = buildList { root?.let { collect(it, covered = false, this) } }

    fun find(number: Int): ScreenItem<T>? = items.getOrNull(number - 1)

    val text: String by lazy {
        val lines = StringBuilder("App: $app\n")
        if (items.isEmpty()) lines.append("Nothing readable here. A screenshot may show more.")
        for (item in items) {
            if (lines.length > MAX_TEXT) {
                lines.append("(${items.size - item.number + 1} more items not shown. Scroll or take a screenshot.)")
                break
            }
            lines.append(item).append('\n')
        }
        lines.trimEnd().toString()
    }

    /** [covered] is set below a button whose own label already includes the texts inside it. */
    private fun collect(node: UiNode<T>, covered: Boolean, into: MutableList<ScreenItem<T>>) {
        val usable = node.clickable || node.editable || node.checked != null
        val label = when {
            // Never passed on, even as dots, because the length says something too.
            node.password -> ""
            usable && node.label.isBlank() -> textsInside(node).distinct().joinToString(", ")
            else -> node.label
        }.replace(Regex("\\s+"), " ").trim().let { if (it.length > MAX_LABEL) it.take(MAX_LABEL) + "\u2026" else it }
        if (usable || node.scrollable || (label.isNotEmpty() && !covered)) {
            if (into.size < MAX_ITEMS) into += ScreenItem(into.size + 1, node, label)
        }
        val coversChildren = covered || (usable && node.label.isBlank())
        for (child in node.children) collect(child, coversChildren, into)
    }

    private fun textsInside(node: UiNode<T>): List<String> = node.children.flatMap { child ->
        when {
            child.password || child.clickable || child.editable -> emptyList()
            child.label.isNotBlank() -> listOf(child.label)
            else -> textsInside(child)
        }
    }

    private companion object {
        const val MAX_ITEMS = 400
        const val MAX_LABEL = 300
        const val MAX_TEXT = 14_000
    }
}

/** A picture of the screen, made smaller for sending. [scale] turns its coordinates back into screen ones. */
class Screenshot(val jpeg: ByteArray, val width: Int, val height: Int, val scale: Float)
