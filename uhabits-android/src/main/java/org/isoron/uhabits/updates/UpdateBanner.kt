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

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.util.Log
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.AppCompatButton
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import org.isoron.uhabits.R
import org.isoron.uhabits.utils.dp
import org.isoron.uhabits.utils.showMessage
import org.isoron.uhabits.utils.sres
import org.isoron.uhabits.utils.startActivitySafely
import org.json.JSONException
import java.io.File
import java.io.IOException

/** Appears above the list of habits when there is a new version, with a button to install it. */
class UpdateBanner(context: Context) : LinearLayout(context) {
    private val activity = context as Activity
    private val checker = UpdateChecker(context.applicationContext)
    private val job = SupervisorJob()
    private val scope = CoroutineScope(Dispatchers.Main + job)
    private var downloadJob: Job? = null

    private val label = TextView(context).apply {
        layoutParams = LayoutParams(0, WRAP_CONTENT, 1f)
        setTextColor(sres.getColor(R.attr.contrast100))
    }
    private val button = AppCompatButton(context).apply {
        setText(R.string.update_install)
        setOnClickListener { checker.knownUpdate?.let { install(it) } }
    }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val padding = dp(12f).toInt()
        setPadding(padding, 0, padding, 0)
        addView(label)
        addView(button)
        showKnownUpdate()
    }

    /** Checks in the background, at most once per day. Failures are ignored. */
    fun checkDaily() {
        showKnownUpdate()
        if (!checker.isCheckDue) return
        scope.launch {
            runCheck()
        }
    }

    /** Checks immediately, and always tells the user what happened. */
    fun checkNow() {
        scope.launch {
            val message = when {
                !runCheck() -> resources.getString(R.string.update_check_failed)
                checker.knownUpdate == null ->
                    resources.getString(R.string.update_none, checker.installedVersion)
                else -> return@launch
            }
            activity.showMessage(message)
        }
    }

    private suspend fun runCheck(): Boolean {
        val succeeded = try {
            checker.check()
            true
        } catch (e: IOException) {
            Log.w("UpdateBanner", "Could not check for updates", e)
            false
        } catch (e: JSONException) {
            Log.w("UpdateBanner", "Could not read the list of versions", e)
            false
        }
        showKnownUpdate()
        return succeeded
    }

    private fun showKnownUpdate() {
        if (downloadJob?.isActive == true) return
        val update = checker.knownUpdate
        visibility = if (update == null) GONE else VISIBLE
        button.isEnabled = true
        if (update != null) label.text = resources.getString(R.string.update_available, update.version)
    }

    private fun install(update: AppUpdate) {
        if (downloadJob?.isActive == true) return
        button.isEnabled = false
        downloadJob = scope.launch {
            val file = try {
                checker.download(update) { percentage ->
                    label.text = resources.getString(R.string.update_downloading, percentage)
                }
            } catch (e: IOException) {
                Log.w("UpdateBanner", "Could not download the update", e)
                null
            }
            downloadJob = null
            showKnownUpdate()
            if (file == null) {
                activity.showMessage(resources.getString(R.string.update_download_failed))
            } else {
                openInstaller(file)
            }
        }
    }

    private fun openInstaller(file: File) {
        val uri = FileProvider.getUriForFile(context, context.packageName, file)
        activity.startActivitySafely(
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
            }
        )
    }

    override fun onDetachedFromWindow() {
        job.cancelChildren()
        super.onDetachedFromWindow()
    }
}
