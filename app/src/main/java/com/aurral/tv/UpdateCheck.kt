package com.aurral.tv

import android.app.Activity
import android.content.Context
import android.os.SystemClock
import io.github.adamstottdev.updater.AppUpdater
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * The update library only checks in the background once a day, so this asks GitHub quietly
 * on start and resume. When there is a newer release, the library's own TV screen takes over
 * (download, signature check, install).
 */
object UpdateCheck {
    const val OWNER = "Helldodger85"
    const val REPO = "aurral-tv"

    private const val MIN_GAP_MS = 60 * 60 * 1000L
    private const val KEY_OFFERED = "offered_update"
    private var lastCheck = 0L

    fun run(activity: Activity) {
        // An update the library already knows about (respects "Skip this version").
        if (AppUpdater.showIfAvailable(activity)) return

        val now = SystemClock.elapsedRealtime()
        if (lastCheck != 0L && now - lastCheck < MIN_GAP_MS) return
        lastCheck = now

        val installed = AppUpdater.installedVersion(activity)
        thread {
            val latest = latestTag() ?: return@thread
            if (!isNewer(latest, installed)) return@thread
            activity.runOnUiThread {
                val prefs = activity.getSharedPreferences("aurral_tv", Context.MODE_PRIVATE)
                if (!activity.isFinishing && activity.hasWindowFocus() &&
                    prefs.getString(KEY_OFFERED, null) != latest
                ) {
                    prefs.edit().putString(KEY_OFFERED, latest).apply()
                    AppUpdater.checkNow(activity)
                }
            }
        }
    }

    /** Null when offline, when there is no release yet, or when the repository is private. */
    private fun latestTag(): String? = try {
        val connection = URL("https://api.github.com/repos/$OWNER/$REPO/releases/latest")
            .openConnection() as HttpURLConnection
        connection.connectTimeout = 10_000
        connection.readTimeout = 10_000
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        connection.setRequestProperty("User-Agent", "aurral-tv")
        try {
            if (connection.responseCode != 200) null
            else JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
                .optString("tag_name").ifEmpty { null }
        } finally {
            connection.disconnect()
        }
    } catch (e: Exception) {
        null
    }

    private fun isNewer(tag: String, installed: String): Boolean {
        fun parts(v: String) = Regex("""\d+""").findAll(v).map { it.value.toInt() }.toList()
        val a = parts(tag)
        val b = parts(installed)
        for (i in 0 until maxOf(a.size, b.size)) {
            val difference = a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }
            if (difference != 0) return difference > 0
        }
        return false
    }
}
