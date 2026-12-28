/*
 * Copyright (C) 2026 Can Semih Topaç
 *
 * This file is part of Alışkanlık+, which is based on Loop Habit Tracker.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by the
 * Free Software Foundation, either version 3 of the License, or (at your
 * option) any later version.
 *
 * This program is distributed in the hope that it will be useful, but
 * WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY
 * or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for
 * more details.
 *
 * You should have received a copy of the GNU General Public License along
 * with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.isoron.uhabits.updates

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

data class AppUpdate(val version: String, val url: String, val size: Long)

/** Looks for new versions in the releases of the public repository, and downloads them. */
class UpdateChecker(private val context: Context) {
    private val storage = context.getSharedPreferences("updates", Context.MODE_PRIVATE)

    val installedVersion: String
        get() = context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "0"

    val isCheckDue: Boolean
        get() {
            val elapsed = System.currentTimeMillis() - storage.getLong(LAST_CHECK, 0)
            return elapsed < 0 || elapsed > TimeUnit.DAYS.toMillis(1)
        }

    /** Newer version found by the last check, if it has not been installed yet. */
    val knownUpdate: AppUpdate?
        get() {
            val version = storage.getString(VERSION, null) ?: return null
            if (!isNewerVersion(version, installedVersion)) return null
            return AppUpdate(version, storage.getString(URL_KEY, null) ?: return null, storage.getLong(SIZE, 0))
        }

    suspend fun check(): AppUpdate? = withContext(Dispatchers.IO) {
        val connection = open(LATEST_RELEASE_URL)
        val update = try {
            when (connection.responseCode) {
                HttpURLConnection.HTTP_OK -> parseRelease(connection.inputStream.bufferedReader().readText())
                // Nothing has been released yet
                HttpURLConnection.HTTP_NOT_FOUND -> null
                else -> throw IOException("Unexpected response: ${connection.responseCode}")
            }
        } finally {
            connection.disconnect()
        }
        storage.edit {
            putLong(LAST_CHECK, System.currentTimeMillis())
            putString(VERSION, update?.version)
            putString(URL_KEY, update?.url)
            putLong(SIZE, update?.size ?: 0)
        }
        knownUpdate
    }

    /**
     * Downloads the update. Android verifies, before installing, that it was signed with the same
     * key as this app.
     */
    suspend fun download(update: AppUpdate, onProgress: (Int) -> Unit): File = withContext(Dispatchers.IO) {
        val folder = File(context.cacheDir, "updates")
        folder.deleteRecursively()
        folder.mkdirs()
        val file = File(folder, "update.apk")
        val connection = open(update.url)
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                throw IOException("Unexpected response: ${connection.responseCode}")
            }
            var total = 0L
            var lastPercentage = -1
            connection.inputStream.use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        total += count
                        val percentage = (100 * total / update.size).toInt().coerceAtMost(100)
                        if (percentage != lastPercentage) {
                            lastPercentage = percentage
                            withContext(Dispatchers.Main) { onProgress(percentage) }
                        }
                    }
                }
            }
            if (total != update.size) throw IOException("Incomplete download")
        } finally {
            connection.disconnect()
        }
        file
    }

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 30_000
    }

    companion object {
        private const val REPOSITORY = "can-semih-topac/Synchronized_Habit_Tracker_App"
        private const val LATEST_RELEASE_URL = "https://api.github.com/repos/$REPOSITORY/releases/latest"
        private const val DOWNLOAD_PREFIX = "https://github.com/$REPOSITORY/releases/download/"
        private const val LAST_CHECK = "lastCheck"
        private const val VERSION = "version"
        private const val URL_KEY = "url"
        private const val SIZE = "size"

        fun parseRelease(json: String): AppUpdate? {
            val release = JSONObject(json)
            val assets = release.getJSONArray("assets")
            for (i in 0 until assets.length()) {
                val asset = assets.getJSONObject(i)
                val url = asset.getString("browser_download_url")
                val size = asset.getLong("size")
                if (url.startsWith(DOWNLOAD_PREFIX) && url.endsWith(".apk") && size > 0) {
                    return AppUpdate(release.getString("tag_name").removePrefix("v"), url, size)
                }
            }
            return null
        }

        fun isNewerVersion(candidate: String, installed: String): Boolean {
            val a = candidate.split(".").map { it.toIntOrNull() ?: 0 }
            val b = installed.split(".").map { it.toIntOrNull() ?: 0 }
            for (i in 0 until maxOf(a.size, b.size)) {
                val difference = a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }
                if (difference != 0) return difference > 0
            }
            return false
        }
    }
}
