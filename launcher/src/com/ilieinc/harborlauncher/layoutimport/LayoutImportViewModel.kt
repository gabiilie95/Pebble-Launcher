package com.ilieinc.harborlauncher.layoutimport

import android.app.Application
import androidx.lifecycle.AndroidViewModel

/**
 * Keeps the import (read screenshots, the draft under review, edits made to it) across
 * configuration changes: folding or unfolding a foldable, rotating, resizing the window, or the
 * settings screen moving between one pane and two.
 */
class LayoutImportViewModel(application: Application) : AndroidViewModel(application) {
    val session = LayoutImportSession(application)

    override fun onCleared() = session.close()
}
