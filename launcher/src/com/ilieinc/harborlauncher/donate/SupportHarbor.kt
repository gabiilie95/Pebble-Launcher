package com.ilieinc.harborlauncher.donate

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.widget.Toast
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.android.launcher3.R
import com.ilieinc.harborlauncher.HarborLinks
import com.ilieinc.harborlauncher.ui.preferences.about.HorizontalHarborLink
import com.ilieinc.harborlauncher.ui.preferences.components.layout.PreferenceGroupDescription
import com.ilieinc.harborlauncher.ui.preferences.components.layout.PreferenceTemplate
import com.ilieinc.harborlauncher.ui.preferences.components.layout.preferenceGroupItems
import com.ilieinc.harborlauncher.ui.util.isPlayStoreFlavor
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * [Harbor] Optional donations on the About screen. Nothing in Harbor is locked behind them.
 * - Play build: Google Play Billing tips (Play policy requires Play Billing for in-app tips to the developer).
 * - Other builds (GitHub Releases): a link to Harbor's external donation page.
 */
class SupportHarborViewModel(application: Application) : AndroidViewModel(application) {

    private val tipJar: TipJar? = if (isPlayStoreFlavor()) TipJar(application, viewModelScope) else null

    val state: StateFlow<TipJar.State> = tipJar?.state ?: MutableStateFlow(TipJar.State.Unavailable)
    val events = tipJar?.events

    init {
        tipJar?.start()
    }

    fun tip(activity: Activity, tip: TipJar.Tip) {
        tipJar?.launchTip(activity, tip)
    }

    override fun onCleared() {
        tipJar?.release()
    }
}

/** Shows the thank-you and error messages for tips. Call once from the screen that shows [supportHarborItems]. */
@Composable
fun SupportHarborEffects(events: Flow<TipJar.Event>?) {
    val context = LocalContext.current
    if (events == null) return
    LaunchedEffect(events) {
        events.collect { event ->
            val message = when (event) {
                TipJar.Event.Thanks -> R.string.harbor_tip_thanks
                TipJar.Event.Pending -> R.string.harbor_tip_pending
                TipJar.Event.Failed -> R.string.harbor_tip_failed
            }
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
    }
}

fun LazyListScope.supportHarborItems(state: TipJar.State, onTip: (Activity, TipJar.Tip) -> Unit) {
    if (isPlayStoreFlavor()) {
        val tips = (state as? TipJar.State.Ready)?.tips ?: return
        preferenceGroupItems(
            items = tips,
            isFirstChild = false,
            heading = { stringResource(R.string.harbor_support_heading) },
            key = { _, it -> it.productId },
        ) { _, tip ->
            val context = LocalContext.current
            PreferenceTemplate(
                title = { Text(stringResource(tipLabel(tip.productId))) },
                endWidget = {
                    Text(tip.price, color = MaterialTheme.colorScheme.primary)
                },
                onClick = { context.findActivity()?.let { onTip(it, tip) } },
            )
        }
        item { SupportDescription() }
    } else {
        val url = HarborLinks.DONATE ?: return
        preferenceGroupItems(
            count = 1,
            isFirstChild = false,
            heading = { stringResource(R.string.harbor_support_heading) },
        ) {
            HorizontalHarborLink(
                iconResId = R.drawable.ic_donate,
                label = stringResource(R.string.harbor_donate),
                url = url,
            )
        }
        item { SupportDescription() }
    }
}

@Composable
private fun SupportDescription() {
    PreferenceGroupDescription(description = stringResource(R.string.harbor_support_description))
    Spacer(Modifier.requiredHeight(4.dp))
}

private fun tipLabel(productId: String): Int = when (productId) {
    "harbor_tip_small" -> R.string.harbor_tip_small
    "harbor_tip_medium" -> R.string.harbor_tip_medium
    "harbor_tip_large" -> R.string.harbor_tip_large
    else -> R.string.harbor_tip_generic
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
