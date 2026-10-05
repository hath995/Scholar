package com.boox.agent.ui

import android.view.View
import com.boox.agent.boox.Onyx
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Triggers an e-ink refresh after content settles, so pages resolve without
 * ghosting instead of relying on continuous redraw.
 */
object EinkRefresh {
    suspend fun settle(full: Boolean) {
        withContext(Dispatchers.Main) {
            Onyx.refresh(full)
        }
    }

    fun attach(root: View) = Onyx.attachRootView(root)
}
