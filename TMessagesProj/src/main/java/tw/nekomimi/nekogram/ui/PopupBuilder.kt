package tw.nekomimi.nekogram.ui

import android.annotation.SuppressLint
import android.view.View
import org.telegram.messenger.AndroidUtilities
import org.telegram.ui.ActionBar.ActionBarMenuItem
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.ItemOptions
import org.telegram.ui.Components.RecyclerListView
import org.telegram.ui.LaunchActivity

@SuppressLint("ViewConstructor")
class PopupBuilder @JvmOverloads constructor(
    private val anchorView: View,
    private val dialog: Boolean = false
) : ActionBarMenuItem(anchorView.context, null, Theme.ACTION_BAR_WHITE_SELECTOR_COLOR, -0x4c4c4d) {

    private var entries: List<Pair<Int, CharSequence>> = emptyList()
    private var clickListener: ((Int, CharSequence) -> Unit)? = null
    private var selectedIndex: Int = -1

    init {
        setAnchor(anchorView)
        isShowOnTop = dialog
        isVerticalScrollBarEnabled = true
    }

    fun setSelectedIndex(index: Int): PopupBuilder {
        selectedIndex = index
        return this
    }

    fun setItems(items: Array<CharSequence?>, listener: (Int, CharSequence) -> Unit) {
        setItems(items.toList(), listener)
    }

    fun setItems(items: List<CharSequence?>, listener: (Int, CharSequence) -> Unit) {
        removeAllSubItems()
        val collected = ArrayList<Pair<Int, CharSequence>>(items.size)
        for (i in items.indices) {
            val item = items[i] ?: continue
            collected.add(i to item)
            addSubItem(i, item)
        }
        entries = collected
        clickListener = listener
        setDelegate { index ->
            items.getOrNull(index)?.let { listener(index, it) }
        }
    }

    fun show() {
        if (!dialog && showWithItemOptions()) {
            return
        }
        toggleSubMenu()
    }

    private fun showWithItemOptions(): Boolean {
        if (entries.isEmpty() || !anchorView.isAttachedToWindow) {
            return false
        }
        val fragment = LaunchActivity.getSafeLastFragment() ?: return false
        val rootView = fragment.fragmentView ?: return false
        if (!isDescendantOf(anchorView, rootView)) {
            return false
        }
        val options = ItemOptions.makeOptions(fragment, anchorView)
        val parent = anchorView.parent
        if (parent is RecyclerListView) {
            options.setScrimViewBackground(parent.getClipBackground(anchorView))
        }
        if (entries.size > 8) {
            options.setMaxHeight(AndroidUtilities.dp(420f))
        }
        val useCheck = selectedIndex >= 0
        for ((idx, text) in entries) {
            if (useCheck) {
                options.addChecked(idx == selectedIndex, text) {
                    clickListener?.invoke(idx, text)
                }
            } else {
                options.add(text) {
                    clickListener?.invoke(idx, text)
                }
            }
        }
        options.show()
        return true
    }

    private fun isDescendantOf(child: View, ancestor: View): Boolean {
        var current: Any? = child
        while (current is View) {
            if (current === ancestor) {
                return true
            }
            current = current.parent
        }
        return false
    }
}
