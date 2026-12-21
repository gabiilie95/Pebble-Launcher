package com.ilieinc.harborlauncher.allapps.views

import android.content.Context
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import com.android.app.search.LayoutType
import com.android.launcher3.R
import com.android.launcher3.views.BubbleTextHolder
import com.ilieinc.harborlauncher.allapps.SearchKeyboard
import com.ilieinc.harborlauncher.allapps.views.SearchResultView.Companion.FLAG_HIDE_SUBTITLE
import com.ilieinc.harborlauncher.font.FontManager
import com.ilieinc.harborlauncher.launcher
import com.ilieinc.harborlauncher.search.SearchRecents
import com.ilieinc.harborlauncher.search.adapter.CALCULATOR
import com.ilieinc.harborlauncher.search.adapter.HISTORY
import com.ilieinc.harborlauncher.search.adapter.SETTINGS
import com.ilieinc.harborlauncher.search.adapter.SearchTargetCompat
import com.ilieinc.harborlauncher.search.adapter.WEB_SUGGESTION
import com.ilieinc.harborlauncher.util.copyToClipboard

class SearchResultIconRow(context: Context, attrs: AttributeSet?) :
    LinearLayout(context, attrs),
    SearchResultView,
    BubbleTextHolder {

    private var isSmall = false
    private lateinit var icon: SearchResultIcon
    private lateinit var title: TextView
    private lateinit var subtitle: TextView
    private var delimiter: View? = null
    private lateinit var shortcutIcons: Array<SearchResultIcon>

    private var flags = 0

    override fun onFinishInflate() {
        super.onFinishInflate()
        isSmall = id == R.id.search_result_small_icon_row
        icon = ViewCompat.requireViewById(this, R.id.icon)
        icon.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        val iconSize = icon.iconSize
        icon.layoutParams.apply {
            width = iconSize
            height = iconSize
        }
        icon.setTextVisibility(false)
        title = ViewCompat.requireViewById(this, R.id.title)
        subtitle = ViewCompat.requireViewById(this, R.id.subtitle)
        subtitle.isVisible = false
        FontManager.INSTANCE.get(context).setCustomFont(title, R.id.font_heading)
        FontManager.INSTANCE.get(context).setCustomFont(subtitle, R.id.font_body)
        delimiter = findViewById(R.id.delimiter)
        setOnClickListener(icon)

        shortcutIcons = listOf(
            R.id.shortcut_0,
            R.id.shortcut_1,
            R.id.shortcut_2,
        )
            .mapNotNull { findViewById<SearchResultIcon>(it) }
            .toTypedArray()
        shortcutIcons.forEach {
            it.setTextVisibility(false)
            it.layoutParams.apply {
                width = icon.iconSize
                height = icon.iconSize
            }
        }
    }

    override val isQuickLaunch get() = icon.isQuickLaunch || hasFlag(flags, SearchResultView.FLAG_QUICK_LAUNCH)
    override val titleText get() = if (icon.titleText != "") icon.titleText else title.text

    override fun launch(): Boolean {
        performClick()
        return true
    }

    override fun bind(target: SearchTargetCompat, shortcuts: List<SearchTargetCompat>) {
        flags = getFlags(target.extras)

        icon.bind(target) {
            title.text = it.title
            tag = it
        }
        val isSuggestion = (target.layoutType == LayoutType.HORIZONTAL_MEDIUM_TEXT || target.layoutType == LayoutType.WIDGET_LIVE) &&
            target.resultType == SearchTargetCompat.RESULT_TYPE_SUGGESTIONS &&
            (target.packageName == WEB_SUGGESTION || target.packageName == HISTORY)

        val isSetting = target.layoutType == LayoutType.ICON_SLICE &&
            target.resultType == SearchTargetCompat.RESULT_TYPE_SETTING_TILE &&
            target.packageName == SETTINGS

        val isCalculator = target.layoutType == LayoutType.CALCULATOR &&
            target.resultType == SearchTargetCompat.RESULT_TYPE_CALCULATOR &&
            target.packageName == CALCULATOR

        bindShortcuts(shortcuts)
        var showDelimiter = true
        if (isSmall) {
            val textRows = ViewCompat.requireViewById<LinearLayout>(this, R.id.text_rows)
            if (target.layoutType == LayoutType.HORIZONTAL_MEDIUM_TEXT) {
                showDelimiter = false
                layoutParams.height = resources.getDimensionPixelSize(R.dimen.search_result_row_medium_height)
                textRows.orientation = VERTICAL
                subtitle.setPadding(0, 0, 0, 0)
            } else {
                layoutParams.height = resources.getDimensionPixelSize(R.dimen.search_result_small_row_height)
                textRows.orientation = HORIZONTAL
                val subtitleStartPadding = resources.getDimensionPixelSize(R.dimen.search_result_subtitle_padding_start)
                subtitle.setPaddingRelative(subtitleStartPadding, 0, 0, 0)
            }
        }
        setSubtitleText(target.searchAction?.subtitle, showDelimiter)
        if (shouldHandleClick(target) && !isSmall) {
            setOnClickListener {
                target.searchAction?.intent?.let { intent -> handleSearchTargetClick(context, intent) }
            }
        }
        if (isSuggestion || isSetting) {
            layoutParams.height = resources.getDimensionPixelSize(R.dimen.search_result_small_row_height)
            setOnClickListener {
                // [Harbor] Save the full suggestion in recent searches, not the partly typed text.
                if (isSuggestion) target.searchAction?.title?.toString()?.let { SearchRecents.onSuggestionPicked(context, it) }
                target.searchAction?.intent?.let { intent -> handleSearchTargetClick(context, intent) }
            }
        }
        // [Harbor] History has a dedicated recycler view type. Fit more rows above the keyboard.
        if (isSmall && target.packageName == HISTORY) {
            layoutParams.height = resources.getDimensionPixelSize(R.dimen.harbor_history_height)
            (icon.layoutParams as LayoutParams).apply {
                gravity = Gravity.CENTER_VERTICAL
                topMargin = 0
                bottomMargin = 0
            }
            val query = target.searchAction?.title?.toString().orEmpty()
            // [Harbor] Offer removal without running the search, including holds on the clock or edit arrow.
            val remove = OnLongClickListener {
                val activity = context.launcher
                PopupMenu(context, this).apply {
                    menu.add(R.string.harbor_remove_recent).setOnMenuItemClickListener {
                        SearchRecents.remove(activity, query) { success ->
                            if (success) activity.appsView.searchUiManager.refreshResults()
                            else Toast.makeText(activity, R.string.harbor_remove_failed, Toast.LENGTH_SHORT).show()
                        }
                        true
                    }
                    show()
                }
                true
            }
            setOnLongClickListener(remove)
            icon.setOnLongClickListener(remove)
            icon.setOnClickListener { performClick() }
            ViewCompat.requireViewById<View>(this, R.id.harbor_refine_search).apply {
                setOnLongClickListener(remove)
                isVisible = true
                contentDescription = context.getString(R.string.harbor_refine_search, query)
                setOnClickListener {
                    val input = context.launcher.appsView.searchUiManager.editText ?: return@setOnClickListener
                    input.requestFocus()
                    input.setText(query)
                    input.setSelection(input.length())
                    SearchKeyboard.show(input)
                }
            }
        }
        if (isCalculator) {
            setOnClickListener {
                copyToClipboard(
                    context = context,
                    text = target.extras.getString("result").toString(),
                    toastMessage = context.getString(R.string.calculator_search_result_copied_toast),
                )
            }
        }
    }

    private fun setSubtitleText(subtitleText: CharSequence?, showDelimiter: Boolean) {
        if (subtitleText.isNullOrEmpty() || icon.hasFlag(FLAG_HIDE_SUBTITLE)) {
            subtitle.isVisible = false
            delimiter?.isVisible = false
        } else {
            subtitle.text = subtitleText
            subtitle.isVisible = true
            delimiter?.isVisible = showDelimiter
        }
    }

    private fun bindShortcuts(shortcuts: List<SearchTargetCompat>) {
        shortcutIcons.forEachIndexed { index, icon ->
            if (index < shortcuts.size) {
                icon.isVisible = true
                icon.bind(shortcuts[index], emptyList())
            } else {
                icon.isVisible = false
            }
        }
    }

    override fun getBubbleText() = icon
}
