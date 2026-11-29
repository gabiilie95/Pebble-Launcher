package com.ilieinc.harborlauncher.search.algorithms

import android.content.Context
import com.android.launcher3.LauncherAppState
import com.android.launcher3.R
import com.android.launcher3.allapps.BaseAllAppsAdapter
import com.android.launcher3.search.SearchCallback
import com.ilieinc.harborlauncher.preferences.PreferenceManager
import com.ilieinc.harborlauncher.preferences2.PreferenceManager2
import com.ilieinc.harborlauncher.preferences2.firstCached
import com.ilieinc.harborlauncher.search.adapter.SearchLinksTarget
import com.ilieinc.harborlauncher.search.adapter.SearchTargetCompat
import com.ilieinc.harborlauncher.search.adapter.SearchTargetFactory
import com.ilieinc.harborlauncher.search.algorithms.engine.ActionsSectionBuilder
import com.ilieinc.harborlauncher.search.algorithms.engine.AppsAndShortcutsSectionBuilder
import com.ilieinc.harborlauncher.search.algorithms.engine.CalculationSectionBuilder
import com.ilieinc.harborlauncher.search.algorithms.engine.ContactsSectionBuilder
import com.ilieinc.harborlauncher.search.algorithms.engine.EmptyStateSectionBuilder
import com.ilieinc.harborlauncher.search.algorithms.engine.FilesSectionBuilder
import com.ilieinc.harborlauncher.search.algorithms.engine.HistorySectionBuilder
import com.ilieinc.harborlauncher.search.algorithms.engine.SearchProvider
import com.ilieinc.harborlauncher.search.algorithms.engine.SearchResult
import com.ilieinc.harborlauncher.search.algorithms.engine.SearchSettingsSectionBuilder
import com.ilieinc.harborlauncher.search.algorithms.engine.SectionBuilder
import com.ilieinc.harborlauncher.search.algorithms.engine.SettingsSectionBuilder
import com.ilieinc.harborlauncher.search.algorithms.engine.WebSuggestionsSectionBuilder
import com.ilieinc.harborlauncher.search.algorithms.engine.provider.CalculatorSearchProvider
import com.ilieinc.harborlauncher.search.algorithms.engine.provider.ContactsSearchProvider
import com.ilieinc.harborlauncher.search.algorithms.engine.provider.FileSearchProvider
import com.ilieinc.harborlauncher.search.algorithms.engine.provider.HistorySearchProvider
import com.ilieinc.harborlauncher.search.algorithms.engine.provider.SettingsSearchProvider
import com.ilieinc.harborlauncher.search.algorithms.engine.provider.ShortcutSearchProvider
import com.ilieinc.harborlauncher.search.algorithms.engine.provider.apps.AppMatcher
import com.ilieinc.harborlauncher.search.algorithms.engine.provider.apps.AppSearchProvider
import com.ilieinc.harborlauncher.search.algorithms.engine.provider.apps.MatchType
import com.ilieinc.harborlauncher.search.algorithms.engine.provider.web.CustomWebSearchProvider
import com.ilieinc.harborlauncher.search.algorithms.engine.provider.web.WebSuggestionProvider
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class HarborLocalSearchAlgorithm(context: Context) : HarborSearchAlgorithm(context) {

    private val appState = LauncherAppState.getInstance(context)

    private val coroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var currentJob: Job? = null
    private var modelRetryJob: Job? = null

    private val appSearchProvider = AppSearchProvider
    private val shortcutSearchProvider = ShortcutSearchProvider
    private val historySearchProvider = HistorySearchProvider

    private val searchProviders: List<SearchProvider> = listOf(
        SettingsSearchProvider,
        FileSearchProvider,
        ContactsSearchProvider,
        WebSuggestionProvider,
    )

    override fun doSearch(query: String, callback: SearchCallback<BaseAllAppsAdapter.AdapterItem>) {
        modelRetryJob?.cancel()
        modelRetryJob = appState.model.runWhenModelLoaded(coroutineScope) { apps ->
            val appResults = appSearchProvider.search(context, query, apps)
            val shortcutResults = shortcutSearchProvider.search(context, appResults, query) // [Harbor] query: cross-app actions

            currentJob?.cancel()
            currentJob = coroutineScope.launch {
                // Each provider flow starts by emitting an empty list so that combine() can
                // produce a first value without waiting for the slowest provider (e.g. web
                // suggestions blocked on a network roundtrip, or contacts/files with no
                // timeout). App and shortcut matches are computed synchronously above, so this
                // lets them appear immediately and then be augmented as providers complete.
                // See issue #7325 (symptom 1: results gated behind the slowest provider).
                val nonAppProvidersFlow = combine(
                    searchProviders.map { provider ->
                        provider.search(context, query).onStart { emit(emptyList()) }
                    },
                ) { resultsArray ->
                    resultsArray.toList().flatten()
                }

                nonAppProvidersFlow.collect { nonAppResults ->
                    val calcResult = CalculatorSearchProvider.search(context, query)
                        .firstOrNull()

                    val allResults = appResults + shortcutResults + (calcResult ?: emptyList()) + nonAppResults + generateActionResults(query)

                    val searchTargets = translateToSearchTargets(allResults)
                    // [Harbor] No app or calculator match: Enter runs the web search.
                    // A typo-tolerant (fuzzy) app match alone does not count, so "weather" still searches the web.
                    if (!hasStrongAppMatch(appResults, query) && calcResult.isNullOrEmpty()) {
                        setWebSearchQuickLaunch(searchTargets)
                    }
                    setFirstItemQuickLaunch(searchTargets)
                    val adapterItems = transformSearchResults(searchTargets)
                    withContext(Dispatchers.Main) {
                        callback.onSearchResult(query, ArrayList(adapterItems))
                    }
                }
            }
        }
    }

    override fun doZeroStateSearch(callback: SearchCallback<BaseAllAppsAdapter.AdapterItem>) {
        modelRetryJob?.cancel()
        currentJob?.cancel()

        val prefs = PreferenceManager.getInstance(context)
        val historyEnabled = prefs.searchResulRecentSuggestion.get()

        if (!historyEnabled) {
            callback.clearSearchResult()
        } else {
            currentJob = coroutineScope.launch {
                val prefs2 = PreferenceManager2.getInstance(context)
                val maxHistory = prefs2.maxRecentResultCount.firstCached()

                val historyResults = historySearchProvider.getRecentKeywords(context, maxHistory)

                val resultsToTranslate = if (historyResults.isNotEmpty()) {
                    historyResults + listOf(SearchResult.Action.SearchSettings)
                } else {
                    listOf(
                        SearchResult.Action.EmptyState(
                            titleRes = R.string.search_empty_state_title,
                            subtitleRes = R.string.search_empty_state_no_history_subtitle,
                        ),
                        SearchResult.Action.SearchSettings,
                    )
                }

                val searchTargets = translateToSearchTargets(resultsToTranslate)
                val adapterItems = transformSearchResults(searchTargets)
                withContext(Dispatchers.Main) {
                    callback.onSearchResult("", ArrayList(adapterItems))
                }
            }
        }
    }

    // [Harbor]
    private fun hasStrongAppMatch(appResults: List<SearchResult.App>, query: String): Boolean {
        val q = query.trim().lowercase(Locale.getDefault())
        return appResults.any { AppMatcher.match(it.data.title.toString(), q).type != MatchType.FUZZY }
    }

    override fun cancel(interruptActiveRequests: Boolean) {
        modelRetryJob?.cancel()
        currentJob?.cancel()
    }

    private fun generateActionResults(query: String): List<SearchResult.Action> {
        val actions = mutableListOf<SearchResult.Action>()
        val prefs = PreferenceManager.getInstance(context)
        val prefs2 = PreferenceManager2.getInstance(context)

        if (prefs.searchResultStartPageSuggestion.get()) {
            val provider = prefs2.webSuggestionProvider.firstCached()
            val webProvider = provider.configure(context)

            val providerName = if (webProvider is CustomWebSearchProvider) {
                webProvider.getDisplayName()
            } else {
                context.getString(webProvider.label)
            }

            actions.add(
                SearchResult.Action.WebSearch(
                    query = query,
                    providerName = providerName,
                    searchUrl = webProvider.getSearchUrl(query),
                    providerIconRes = webProvider.iconRes,
                    tintIcon = webProvider is CustomWebSearchProvider,
                ),
            )
        }

        if (SearchLinksTarget.resolveMarketSearchActivity(context) != null) {
            actions.add(SearchResult.Action.MarketSearch(query = query))
        }

        actions.add(SearchResult.Action.SearchSettings)

        return actions
    }

    private val sectionBuilders: List<SectionBuilder> = listOf(
        AppsAndShortcutsSectionBuilder,
        CalculationSectionBuilder,
        WebSuggestionsSectionBuilder,
        ContactsSectionBuilder,
        FilesSectionBuilder,
        SettingsSectionBuilder,
        HistorySectionBuilder,
        ActionsSectionBuilder,
        EmptyStateSectionBuilder,
        SearchSettingsSectionBuilder,
    )

    private fun translateToSearchTargets(
        results: List<SearchResult>,
    ): List<SearchTargetCompat> {
        val factory = SearchTargetFactory(context)

        // The new function is just a flatMap. It's declarative and beautiful.
        return sectionBuilders.flatMap { builder ->
            builder.build(context, factory, results)
        }
    }
}
