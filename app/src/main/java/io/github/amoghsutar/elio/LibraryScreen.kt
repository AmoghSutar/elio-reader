package io.github.amoghsutar.elio

import android.app.Activity
import android.app.AlertDialog
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.widget.doAfterTextChanged
import kotlin.math.roundToInt

/** The home screen: search, filters and a card per page. */
class LibraryScreen(private val activity: Activity, private val library: Library, private val actions: Actions) {

    interface Actions {
        fun openPage(url: String)
        fun offerLink(url: String)
        fun saveOffline(page: Page)
        fun remove(page: Page)
        fun isWaiting(page: Page): Boolean
        fun libraryChanged()
        fun backUp()
        fun restore()
    }

    private val search: EditText = activity.findViewById(R.id.search)
    private val chips: LinearLayout = activity.findViewById(R.id.chips)
    private val grid: GridView = activity.findViewById(R.id.pages)
    private val empty: TextView = activity.findViewById(R.id.no_pages)
    private val density = activity.resources.displayMetrics.density

    private class Filter(val name: String, val category: Boolean, val test: (Page) -> Boolean)
    private var chosen = 0
    private var filters = emptyList<Filter>()
    var shown = emptyList<Page>()
        private set

    private val cards = Cards()

    init {
        grid.adapter = cards
        grid.setOnItemClickListener { _, _, i, _ -> hideKeyboard(); actions.openPage(shown[i].url) }
        search.doAfterTextChanged { refresh() }
        search.setOnEditorActionListener { _, _, _ ->
            val link = InkStore.toAddress(search.text.toString())
            hideKeyboard()
            if (link != null) { search.setText(""); actions.offerLink(link) }
            true
        }
        activity.findViewById<View>(R.id.library_menu).setOnClickListener { button ->
            PopupMenu(activity, button).apply {
                menu.add(R.string.back_up).setOnMenuItemClickListener { actions.backUp(); true }
                menu.add(R.string.restore).setOnMenuItemClickListener { actions.restore(); true }
            }.show()
        }
    }

    fun refresh() {
        fun text(id: Int) = activity.getString(id)
        filters = listOf(
            Filter(text(R.string.all), false) { true },
            Filter(text(R.string.favourites), false) { it.favourite },
            Filter(text(R.string.to_read), false) { it.status == Status.TO_READ },
            Filter(text(R.string.reading), false) { it.status == Status.READING },
            Filter(text(R.string.finished), false) { it.status == Status.FINISHED },
        ) + library.categories.map { c -> Filter(c, true) { c in it.categories } }
        if (chosen >= filters.size) chosen = 0

        chips.removeAllViews()
        filters.forEachIndexed { i, f ->
            val chip = chip(f.name)
            chip.isSelected = i == chosen
            chip.setOnClickListener { chosen = i; refresh() }
            if (f.category) chip.setOnLongClickListener { deleteCategory(f.name); true }
            chips.addView(chip)
        }
        chips.addView(chip("+").apply {
            contentDescription = activity.getString(R.string.new_category)
            setOnClickListener { newCategory { refresh() } }
        })

        val words = search.text.toString().trim().lowercase().split(' ').filter { it.isNotEmpty() }
        val isLink = InkStore.toAddress(search.text.toString()) != null
        shown = library.pages
            .filter { filters[chosen].test(it) }
            .filter { p -> isLink || words.all { w -> w in p.name.lowercase() || w in p.url.lowercase() || p.categories.any { w in it.lowercase() } } }
            .sortedByDescending { maxOf(it.opened, it.added) }
        empty.visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE
        empty.setText(if (library.pages.isEmpty()) R.string.library_empty else R.string.nothing_here)
        cards.notifyDataSetChanged()
    }

    private fun chip(label: String) = TextView(activity).apply {
        text = label
        textSize = 15f
        gravity = Gravity.CENTER
        setTextColor(activity.getColorStateList(R.color.chip_text))
        setBackgroundResource(R.drawable.chip_bg)
        minWidth = (48 * density).roundToInt()
        val side = (16 * density).roundToInt()
        setPadding(side, 0, side, 0)
        layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, (40 * density).roundToInt()).apply {
            val gap = (4 * density).roundToInt()
            setMargins(gap, 0, gap, 0)
        }
    }

    private inner class Cards : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(i: Int): Any = shown[i]
        override fun getItemId(i: Int) = shown[i].url.hashCode().toLong()
        override fun getView(i: Int, old: View?, parent: ViewGroup): View {
            val v = old ?: activity.layoutInflater.inflate(R.layout.card, parent, false)
            val p = shown[i]
            v.findViewById<TextView>(R.id.card_site).text = (listOf(p.site) + p.categories).joinToString(" · ")
            v.findViewById<TextView>(R.id.card_title).text = p.name
            val percent = (p.progress * 100).roundToInt()
            v.findViewById<ProgressBar>(R.id.card_progress).progress = percent
            v.findViewById<TextView>(R.id.card_state).text = listOfNotNull(
                activity.getString(when {
                    actions.isWaiting(p) -> R.string.state_waiting
                    p.savedAt > 0 -> R.string.state_offline
                    else -> R.string.state_online
                }),
                if (p.opened > 0) "$percent%" else null,
                if (p.notes > 0) activity.resources.getQuantityString(R.plurals.notes_count, p.notes, p.notes) else null,
            ).joinToString(" · ")
            v.findViewById<ImageButton>(R.id.card_star).apply {
                setImageResource(if (p.favourite) R.drawable.ic_star_on else R.drawable.ic_star)
                setOnClickListener { p.favourite = !p.favourite; changed() }
            }
            v.findViewById<View>(R.id.card_menu).setOnClickListener { menu(it, p) }
            return v
        }
    }

    private fun changed() { actions.libraryChanged(); refresh() }

    private fun menu(anchor: View, page: Page) = PopupMenu(activity, anchor).apply {
        menu.addSubMenu(R.string.status).apply {
            listOf(R.string.to_read to Status.TO_READ, R.string.reading to Status.READING, R.string.finished to Status.FINISHED)
                .forEach { (name, status) ->
                    add(1, 0, 0, name).setChecked(page.status == status).setOnMenuItemClickListener { page.status = status; changed(); true }
                }
            setGroupCheckable(1, true, true)
        }
        menu.add(R.string.categories).setOnMenuItemClickListener { chooseCategories(page); true }
        menu.add(if (page.savedAt > 0) R.string.update_offline else R.string.save_offline)
            .setOnMenuItemClickListener { actions.saveOffline(page); true }
        menu.add(R.string.remove).setOnMenuItemClickListener {
            AlertDialog.Builder(activity).setMessage(activity.getString(R.string.remove_page, page.name))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.remove) { _, _ -> actions.remove(page) }.show()
            true
        }
    }.show()

    private fun chooseCategories(page: Page) {
        if (library.categories.isEmpty()) return newCategory { page.categories += it; changed() }
        val names = library.categories.toTypedArray()
        AlertDialog.Builder(activity).setTitle(R.string.categories)
            .setMultiChoiceItems(names, BooleanArray(names.size) { names[it] in page.categories }) { _, i, on ->
                if (on) page.categories += names[i] else page.categories -= names[i]
            }
            .setPositiveButton(R.string.save, null)
            .setNeutralButton(R.string.new_category) { _, _ -> newCategory { page.categories += it; changed() } }
            .setOnDismissListener { changed() }
            .show()
    }

    private fun newCategory(then: (String) -> Unit) {
        val input = EditText(activity).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            maxLines = 1
        }
        val side = (20 * density).roundToInt()
        AlertDialog.Builder(activity).setTitle(R.string.new_category)
            .setView(FrameLayout(activity).apply { setPadding(side, side / 2, side, 0); addView(input) })
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.save) { _, _ ->
                val name = input.text.toString().trim()
                if (name.isEmpty()) return@setPositiveButton
                val existing = library.categories.find { it.equals(name, ignoreCase = true) }
                if (existing == null) library.categories += name
                actions.libraryChanged()
                then(existing ?: name)
            }.show()
        input.requestFocus()
    }

    private fun deleteCategory(name: String) {
        AlertDialog.Builder(activity).setMessage(activity.getString(R.string.delete_category, name))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.delete) { _, _ ->
                library.categories -= name
                library.pages.forEach { it.categories -= name }
                chosen = 0
                changed()
            }.show()
    }

    private fun hideKeyboard() {
        activity.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(search.windowToken, 0)
        search.clearFocus()
    }
}
