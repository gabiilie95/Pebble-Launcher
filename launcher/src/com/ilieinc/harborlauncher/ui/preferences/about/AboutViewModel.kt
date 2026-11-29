package com.ilieinc.harborlauncher.ui.preferences.about

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.android.launcher3.BuildConfig
import com.android.launcher3.R
import com.ilieinc.harborlauncher.HarborLinks
import com.ilieinc.harborlauncher.preferences.PreferenceManager
import com.ilieinc.harborlauncher.preferences2.PreferenceManager2
import com.ilieinc.harborlauncher.preferences2.firstCached
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import retrofit2.create

class AboutViewModel(
    application: Application,
) : AndroidViewModel(application) {

    private val api: GitHubService = gitHubApiRetrofit.create()
    private val prefs: PreferenceManager = PreferenceManager.getInstance(application)
    private val prefs2: PreferenceManager2 = PreferenceManager2.getInstance(application)

    private val nightlyBuildsRepository = NightlyBuildsRepository(
        applicationContext = application,
        api = api,
    )

    val uiState: StateFlow<AboutUiState>
        field = MutableStateFlow(AboutUiState())

    val updateState = nightlyBuildsRepository.updateState

    init {
        uiState.update {
            it.copy(
                versionName = if (prefs.hideVersionInfo.get()) {
                    prefs.pseudonymVersion.get() + " (pseudonym)"
                } else {
                    BuildConfig.VERSION_NAME
                },
                commitHash = BuildConfig.COMMIT_HASH,
                coreTeam = team,
                topLinks = topLinks,
                bottomLinks = bottomLinks,
            )
        }

        // Check if the build variant is Nightly
        // AND check if user has enabled auto updater (available to Nightly variant)
        // OR check if user has overridden it in debug flags (available to All variant)
        if (BuildConfig.APPLICATION_ID.contains("nightly") && prefs2.autoUpdaterNightly.firstCached()) {
            nightlyBuildsRepository.checkForUpdate()
            viewModelScope.launch {
                nightlyBuildsRepository.updateState.collect { state ->
                    uiState.update { it.copy(updateState = state) }
                }
            }
        }
    }

    fun downloadUpdate() {
        nightlyBuildsRepository.downloadUpdate()
    }

    fun installUpdate(file: File, forceInstall: Boolean = false) {
        nightlyBuildsRepository.installUpdate(file, forceInstall)
    }

    fun resetToDownloaded(file: File) {
        nightlyBuildsRepository.resetToDownloaded(file)
    }

    companion object {
        // [Harbor] Harbor's creator. Lawnchair is credited as a team in bottomLinks instead of by individual names.
        private val team = listOf(
            TeamMember(
                name = "Gabriel Ilie",
                role = Role.Creator,
                photoUrl = "https://avatars.githubusercontent.com/u/10545633",
                socialUrl = HarborLinks.CREATOR_GITHUB,
            ),
        )

        // [Harbor] Harbor's own links instead of Lawnchair's channels (news, support, translations, donations).
        private val topLinks = listOf(
            Link(
                iconResId = R.drawable.ic_new_releases,
                labelResId = R.string.harbor_releases,
                url = HarborLinks.RELEASES,
            ),
            Link(
                iconResId = R.drawable.ic_help,
                labelResId = R.string.harbor_report_issue,
                url = HarborLinks.ISSUES,
            ),
            Link(
                iconResId = R.drawable.ic_github,
                labelResId = R.string.github,
                url = HarborLinks.REPO,
            ),
        )

        // [Harbor] Credits the Lawnchair team as a whole (linking its project) instead of listing individual names.
        private val bottomLinks = listOf(
            Link(
                iconResId = R.drawable.ic_github,
                labelResId = R.string.harbor_lawnchair_team,
                url = HarborLinks.LAWNCHAIR_REPO,
            ),
            Link(
                iconResId = R.drawable.ic_website,
                labelResId = R.string.harbor_lawnchair_website,
                url = HarborLinks.LAWNCHAIR_WEBSITE,
            ),
            // [Harbor] Lawnchair's licence, which Harbor's use of its code follows.
            Link(
                iconResId = R.drawable.ic_about,
                labelResId = R.string.harbor_lawnchair_license,
                url = HarborLinks.LAWNCHAIR_LICENSE,
            ),
        )

    }
}
