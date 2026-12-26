package com.aurral.tv

import android.app.Application
import io.github.adamstottdev.updater.AppUpdater
import io.github.adamstottdev.updater.BackgroundPrompt
import io.github.adamstottdev.updater.UpdaterConfig

class AurralApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppUpdater.init(
            this,
            UpdaterConfig(
                owner = UpdateCheck.OWNER,
                repo = UpdateCheck.REPO,
                // Never pop anything over the music; updates are offered when the app is opened.
                backgroundPrompt = BackgroundPrompt.NONE,
            )
        )
    }
}
