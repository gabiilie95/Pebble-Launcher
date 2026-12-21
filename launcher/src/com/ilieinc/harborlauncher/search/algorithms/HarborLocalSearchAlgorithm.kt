package com.ilieinc.harborlauncher.search.algorithms

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.android.app.search.LayoutType
import com.android.launcher3.LauncherAppState
import com.android.launcher3.R
import com.android.launcher3.allapps.BaseAllAppsAdapter
import com.android.launcher3.search.SearchCallback
import com.ilieinc.harborlauncher.launcherNullable
import com.ilieinc.harborlauncher.preferences.PreferenceManager
import com.ilieinc.harborlauncher.preferences2.PreferenceManager2
import com.ilieinc.harborlauncher.preferences2.firstCached
import com.ilieinc.harborlauncher.search.RecentSearchApps
import com.ilieinc.harborlauncher.search.adapter.SPACE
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
import com.ilieinc.harborlauncher.search.core.SearchContinuity
import com.ilieinc.harborlauncher.search.core.WebSuggestionList
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class HarborLocalSearchAlgorithm(context: Context) : HarborSearchAlgorithm(context) {

    private val appState = LauncherAppState.getInstance(context)

    private val coroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var currentJob: Job? = null
    private var modelRetryJob: Job? = null

    private val appSearchProvider = AppSearchProvider
    private val shortcutSearchProvider = ShortcutSearchProvider
    private val historySearchProvider = HistorySearchProvider

    private val searchProviders: List<SearchProvider> = listOf(
        HistorySearchProvider, // [Harbor] Matching history while typing.
        SettingsSearchProvider,
        FileSearchProvider,
        ContactsSearchProvider,
        WebSuggestionProvider,
    )

    // [Harbor] Results from the previous query, per provider, so sections keep their place while typing.
    private class ProviderSnapshot(val query: String, val results: Map<String, List<SearchResult>>)

    @Volatile
    private var lastSnapshot: ProviderSnapshot? = null

    // [Harbor] A refresh after removing a recent must not replay cached history, even briefly.
    fun refreshRecents(query: String, callback: SearchCallback<BaseAllAppsAdapter.AdapterItem>) {
        cancel(true)
        lastSnapshot = null
        if (query.isBlank()) doZeroStateSearch(callback) else doSearch(query.trim(), callback)
    }

    override fun doSearch(query: String, callback: SearchCallback<BaseAllAppsAdapter.AdapterItem>) {
        modelRetryJob?.cancel()
        currentJob?.cancel() // [Harbor] Stop a pending empty-query result as soon as typing starts.
        modelRetryJob = appState.model.runWhenModelLoaded(coroutineScope) { apps ->
            val appResults = appSearchProvider.search(context, query, apps)
            val shortcutResults = shortcutSearchProvider.search(context, appResults, query) // [Harbor] query: cross-app actions

            currentJob?.cancel()
            currentJob = coroutineScope.launch {
                // [Harbor] Steady results while typing (Pixel Launcher keeps its list still as you type):
                // 1. Apps and shortcuts show at once. The other sections keep the previous query's results while
                //    the new query is a continuation, instead of collapsing and popping back in.
                // 2. The other providers' new results are gathered and shown together, once all of them have
                //    answered or SETTLE_MS has passed, so the list changes once instead of once per provider.
                //    Results gated behind the slowest provider (upstream issue #7325) stay fixed by the deadline.
                // 3. Web suggestions (a network request) wait WEB_DEBOUNCE_MS, so fast typing doesn't fire a
                //    request, and a reflow, for every letter.
                // Section order is fixed by sectionBuilders and each provider keeps its own order.
                val previous = lastSnapshot
                val latest = LinkedHashMap<String, List<SearchResult>>()
                searchProviders.forEach { provider ->
                    latest[provider.id] = if (previous != null && SearchContinuity.continues(previous.query, query)) {
                        // [Harbor] Never show a previous query's history under a new prefix.
                        previous.results[provider.id].orEmpty().filter {
                            it !is SearchResult.History || it.data.getValueByKey("display1")?.let { text ->
                                text.startsWith(query.trim(), true) && !text.equals(query.trim(), true)
                            } == true
                        }
                    } else {
                        emptyList()
                    }
                }
                val calcResult = CalculatorSearchProvider.search(context, query).firstOrNull().orEmpty()
                val webRows = webSuggestionRows()
                val actionResults = generateActionResults(query)

                suspend fun publish() {
                    val nonAppResults = searchProviders.flatMap { provider ->
                        val results = latest[provider.id].orEmpty()
                        if (provider === WebSuggestionProvider) withTypedQuery(results, query, webRows) else results
                    }
                    // [Harbor] A previous search can also be a live web suggestion. Show it once.
                    val history = nonAppResults.filterIsInstance<SearchResult.History>()
                        .mapNotNull { it.data.getValueByKey("display1")?.lowercase() }.toSet()
                    val unique = nonAppResults.filterNot { it is SearchResult.WebSuggestion && it.suggestion.lowercase() in history }
                    val allResults = appResults + shortcutResults + calcResult + unique + actionResults

                    val searchTargets = translateToSearchTargets(allResults)
                    // [Harbor] No app or calculator match: Enter runs the web search.
                    // A typo-tolerant (fuzzy) app match alone does not count, so "weather" still searches the web.
                    if (!hasStrongAppMatch(appResults, query) && calcResult.isEmpty()) {
                        setWebSearchQuickLaunch(searchTargets)
                    }
                    setFirstItemQuickLaunch(searchTargets)
                    val adapterItems = transformSearchResults(searchTargets)
                    withContext(Dispatchers.Main) {
                        callback.onSearchResult(query, ArrayList(adapterItems))
                    }
                }

                publish()

                val updates = Channel<Pair<String, List<SearchResult>>>(Channel.UNLIMITED)
                val producer = launch {
                    merge(
                        *searchProviders.map { provider ->
                            providerFlow(provider, query)
                                .map { provider.id to it }
                                .catch { e ->
                                    Log.w(TAG, "Search provider ${provider.id} failed", e)
                                    emit(provider.id to emptyList())
                                }
                        }.toTypedArray(),
                    ).collect { updates.send(it) }
                    updates.close()
                }

                val answered = HashSet<String>()
                fun applyUpdate(update: Pair<String, List<SearchResult>>) {
                    latest[update.first] = update.second
                    answered += update.first
                }

                val deadline = SystemClock.uptimeMillis() + SETTLE_MS
                var open = true
                while (open && answered.size < searchProviders.size) {
                    val remaining = deadline - SystemClock.uptimeMillis()
                    if (remaining <= 0) break
                    val result = withTimeoutOrNull(remaining) { updates.receiveCatching() } ?: break
                    val update = result.getOrNull()
                    if (update == null) open = false else applyUpdate(update)
                }
                lastSnapshot = ProviderSnapshot(query, HashMap(latest))
                publish()

                // Late results (a slow network) update their own section in place.
                for (update in updates) {
                    if (latest[update.first] == update.second) continue
                    applyUpdate(update)
                    lastSnapshot = ProviderSnapshot(query, HashMap(latest))
                    publish()
                }
                producer.join()
            }
        }
    }

    // [Harbor] Provider id and row count of "From the web", or null when web suggestions are off.
    private fun webSuggestionRows(): Pair<String, Int>? {
        if (!PreferenceManager.getInstance(context).searchResultStartPageSuggestion.get()) return null
        val prefs2 = PreferenceManager2.getInstance(context)
        val max = prefs2.maxWebSuggestionResultCount.firstCached()
        if (max <= 0) return null
        return prefs2.webSuggestionProvider.firstCached().configure(context).id to max
    }

    // [Harbor] "From the web" always starts with the typed query, so it shows for every query (see WebSuggestionList).
    private fun withTypedQuery(
        results: List<SearchResult>,
        query: String,
        webRows: Pair<String, Int>?,
    ): List<SearchResult> {
        if (webRows == null) return results
        val (providerId, max) = webRows
        val suggestions = results.filterIsInstance<SearchResult.WebSuggestion>().map { it.suggestion }
        return WebSuggestionList.build(query, suggestions, max).map { SearchResult.WebSuggestion(it, providerId) }
    }

    // [Harbor]
    private fun providerFlow(provider: SearchProvider, query: String): Flow<List<SearchResult>> = if (provider === WebSuggestionProvider) {
        flow {
            delay(WEB_DEBOUNCE_MS)
            emitAll(provider.search(context, query))
        }
    } else {
        provider.search(context, query)
    }

    override fun doZeroStateSearch(callback: SearchCallback<BaseAllAppsAdapter.AdapterItem>) {
        modelRetryJob?.cancel()
        currentJob?.cancel()
        lastSnapshot = null // [Harbor] a new query after clearing starts fresh

        val prefs = PreferenceManager.getInstance(context)
        val historyEnabled = prefs.searchResulRecentSuggestion.get()

        if (!historyEnabled) {
            callback.clearSearchResult()
        } else {
            // [Harbor] Use the drawer's current personal apps and the live column count, including on foldables.
            val launcher = context.launcherNullable
            val installed = launcher?.appsView?.appsStore?.apps.orEmpty()
            val columns = launcher?.deviceProfile?.numShownAllAppsColumns ?: 0
            currentJob = coroutineScope.launch {
                val prefs2 = PreferenceManager2.getInstance(context)
                val maxHistory = prefs2.maxRecentResultCount.firstCached()

                val historyResults = historySearchProvider.getRecentKeywords(context, maxHistory)

                val recentApps = RecentSearchApps.load(context, installed, columns)
                val resultsToTranslate = if (historyResults.isNotEmpty() || recentApps.isNotEmpty()) {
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

                val searchTargets = buildList {
                    if (recentApps.isNotEmpty()) {
                        val factory = SearchTargetFactory(context)
                        add(factory.createHeaderTarget(context.getString(R.string.harbor_recent_apps)))
                        recentApps.forEach { app ->
                            add(factory.createAppSearchTarget(app).apply {
                                extras.putBoolean(RecentSearchApps.EXTRA_RECENT_APP, true)
                            })
                        }
                    }
                    addAll(translateToSearchTargets(resultsToTranslate))
                }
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
                    providerId = webProvider.id, // [Harbor] Google searches open in the Google app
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
        HistorySectionBuilder, // [Harbor] Local matches come before suggestions from the network.
        WebSuggestionsSectionBuilder,
        ContactsSectionBuilder,
        FilesSectionBuilder,
        SettingsSectionBuilder,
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
        }.dropWhile { it.isSpacer } // [Harbor] never start the list with an empty gap
    }

    // [Harbor]
    private val SearchTargetCompat.isSpacer
        get() = layoutType == LayoutType.TEXT_HEADER && searchAction?.title?.toString() == SPACE

    // [Harbor]
    private companion object {
        const val TAG = "HarborLocalSearch"
        const val SETTLE_MS = 400L
        const val WEB_DEBOUNCE_MS = 150L
    }
}
