package com.ilieinc.harborlauncher.allapps.views

import android.content.Context
import android.util.AttributeSet
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import com.android.launcher3.R
import com.android.systemui.shared.system.BlurUtils
import com.ilieinc.harborlauncher.font.FontManager
import com.ilieinc.harborlauncher.launcher
import com.ilieinc.harborlauncher.search.adapter.SPACE
import com.ilieinc.harborlauncher.search.adapter.SPACE_MINI
import com.ilieinc.harborlauncher.search.adapter.SearchTargetCompat
import com.ilieinc.harborlauncher.theme.color.tokens.ColorTokens

class SearchResultText(context: Context, attrs: AttributeSet?) :
    LinearLayout(context, attrs),
    SearchResultView {

    private val launcher = context.launcher
    private lateinit var title: TextView

    override fun onFinishInflate() {
        super.onFinishInflate()
        onFocusChangeListener = launcher.focusHandler
        title = ViewCompat.requireViewById(this, R.id.title)
        if (BlurUtils.supportsBlursOnWindows()) {
            title.setTextColor(ColorTokens.TextColorPrimary.resolveColor(context))
        } else {
            title.setTextColor(ColorTokens.ColorAccent.resolveColor(context))
        }
        FontManager.INSTANCE.get(context).setCustomFont(title, R.id.font_heading)
    }

    override val isQuickLaunch: Boolean get() = false
    override val titleText: CharSequence? get() = title.text
    override fun launch(): Boolean = false

    override fun bind(target: SearchTargetCompat, shortcuts: List<SearchTargetCompat>) {
        title.text = target.searchAction?.title
        val titleText = title.text
        // [Harbor] Trim the two recents headers, restoring normal padding when recycled.
        val compact = titleText.toString() == resources.getString(R.string.harbor_recent_apps) ||
            titleText.toString() == resources.getString(R.string.search_pref_result_history_title)
        val inset = resources.getDimensionPixelSize(if (compact) R.dimen.harbor_recent_header_inset else R.dimen.search_result_text_padding)
        ViewCompat.requireViewById<ViewGroup>(this, R.id.text_rows).apply { setPaddingRelative(paddingStart, inset, paddingEnd, inset) }
        val res = when (titleText) {
            SPACE -> resources.getDimensionPixelSize(R.dimen.space_layout_height)
            SPACE_MINI -> resources.getDimensionPixelSize(R.dimen.space_layout_mini_height)
            else -> resources.getDimensionPixelSize(if (compact) R.dimen.harbor_recent_header_height else R.dimen.search_result_text_height)
        }
        val params = this.layoutParams
        params.width = LayoutParams.MATCH_PARENT
        if (titleText == SPACE || titleText == SPACE_MINI) {
            params.height = res
            minimumHeight = 0
        } else {
            params.height = LayoutParams.WRAP_CONTENT
            minimumHeight = res
        }
        this.layoutParams = params
    }
}
