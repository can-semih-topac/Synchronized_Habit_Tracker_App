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
package org.isoron.uhabits.sync

import android.content.Intent
import android.net.Uri
import android.text.format.DateUtils
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.core.content.ContextCompat
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.isoron.uhabits.R
import org.isoron.uhabits.activities.common.dialogs.Choice
import org.isoron.uhabits.activities.common.dialogs.showChoiceDialog
import org.isoron.uhabits.core.sync.HabitMatch
import org.isoron.uhabits.utils.dismissCurrentAndShow
import org.isoron.uhabits.utils.showMessage
import org.isoron.uhabits.utils.startActivitySafely

/**
 * Everything about synchronization that the user sees in the list of habits. Must be created
 * together with the activity.
 */
class SyncScreen(private val activity: AppCompatActivity) : SyncManager.Listener {
    private lateinit var manager: SyncManager
    private lateinit var toolbar: Toolbar
    private lateinit var refreshLayout: SwipeRefreshLayout
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var pollingJob: Job? = null
    private var connectionJob: Job? = null

    private val signInLauncher =
        activity.registerForActivityResult(StartIntentSenderForResult()) { result ->
            try {
                manager.authorizer.checkResult(result.data)
                connect()
            } catch (e: ApiException) {
                val isCanceled = result.data == null || e.statusCode == CommonStatusCodes.CANCELED
                // Google does not always say whether it refused the account or the user gave up
                if (isCanceled) showNotPublic() else showFailure(e)
            }
        }

    fun onCreate(manager: SyncManager, toolbar: Toolbar, refreshLayout: SwipeRefreshLayout) {
        this.manager = manager
        this.toolbar = toolbar
        this.refreshLayout = refreshLayout
        refreshLayout.setOnRefreshListener { onPulled() }
    }

    fun onResume() {
        manager.addListener(this)
        onSyncStatusChanged()
        pollingJob = scope.launch {
            while (true) {
                if (manager.isEnabled) manager.requestSync()
                delay(if (manager.status == SyncStatus.OFFLINE) POLLING_OFFLINE else POLLING)
            }
        }
    }

    fun onPause() {
        pollingJob?.cancel()
        manager.removeListener(this)
    }

    fun onDestroy() = scope.cancel()

    override fun onSyncStatusChanged() {
        toolbar.subtitle = statusText()
        toolbar.setSubtitleTextColor(ContextCompat.getColor(activity, statusColor()))
    }

    private fun statusText(): String? = when (manager.status) {
        SyncStatus.OFF -> null
        SyncStatus.SYNCING -> R.string.sync_status_syncing
        SyncStatus.UP_TO_DATE -> R.string.sync_status_up_to_date
        SyncStatus.OFFLINE -> R.string.sync_status_offline
        SyncStatus.SIGN_IN_REQUIRED -> R.string.sync_status_sign_in
        SyncStatus.APP_UPDATE_REQUIRED -> R.string.sync_status_app_update
        SyncStatus.FAILED -> R.string.sync_status_failed
    }?.let { activity.getString(it) }

    private fun statusColor(): Int = when (manager.status) {
        SyncStatus.UP_TO_DATE -> R.color.sync_up_to_date
        SyncStatus.SYNCING -> R.color.sync_syncing
        SyncStatus.OFF, SyncStatus.OFFLINE -> R.color.sync_offline
        else -> R.color.sync_failed
    }

    private fun onPulled() {
        if (!manager.isEnabled) {
            refreshLayout.isRefreshing = false
            showDialog()
            return
        }
        scope.launch {
            val succeeded = manager.sync()
            refreshLayout.isRefreshing = false
            when {
                succeeded -> Unit
                manager.status == SyncStatus.SIGN_IN_REQUIRED -> connect()
                manager.status == SyncStatus.OFFLINE ->
                    activity.showMessage(activity.getString(R.string.sync_offline_explanation))
                manager.status == SyncStatus.FAILED -> showDialog()
            }
        }
    }

    /** Shows the current state, and allows the user to turn the synchronization on or off. */
    fun showDialog() {
        val builder = AlertDialog.Builder(activity).setTitle(R.string.sync)
        if (!manager.isEnabled) {
            builder.setMessage(R.string.sync_introduction)
                .setPositiveButton(R.string.sync_connect) { _, _ -> connect() }
                .setNegativeButton(android.R.string.cancel, null)
        } else {
            builder.setMessage(describeStatus())
                .setNegativeButton(R.string.sync_turn_off) { _, _ -> confirmDisable() }
            if (manager.status == SyncStatus.SIGN_IN_REQUIRED) {
                builder.setPositiveButton(R.string.sync_connect) { _, _ -> connect() }
            } else {
                builder.setPositiveButton(R.string.sync_now) { _, _ ->
                    refreshLayout.isRefreshing = true
                    onPulled()
                }
            }
        }
        builder.create().dismissCurrentAndShow()
    }

    private fun describeStatus(): String {
        val lines = mutableListOf(statusText())
        if (manager.status == SyncStatus.FAILED) lines.add(manager.lastError)
        val lastSync = manager.lastSyncTime
        if (lastSync > 0) {
            val now = System.currentTimeMillis()
            if (now - lastSync < DateUtils.MINUTE_IN_MILLIS) {
                lines.add(activity.getString(R.string.sync_last_time_now))
                return lines.filterNotNull().joinToString("\n")
            }
            val time = DateUtils.getRelativeTimeSpanString(
                lastSync,
                now,
                DateUtils.MINUTE_IN_MILLIS
            )
            lines.add(activity.getString(R.string.sync_last_time, time))
        }
        return lines.filterNotNull().joinToString("\n")
    }

    private fun confirmDisable() {
        AlertDialog.Builder(activity)
            .setTitle(R.string.sync_turn_off_question)
            .setMessage(R.string.sync_turn_off_explanation)
            .setPositiveButton(R.string.sync_turn_off) { _, _ -> manager.disable() }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
            .dismissCurrentAndShow()
    }

    /** Signs in if necessary, and combines the data of this device with the others. */
    private fun connect() {
        if (connectionJob?.isActive == true) return
        connectionJob = scope.launch {
            refreshLayout.isRefreshing = true
            try {
                // Even if this device has already joined, checks whether there is access
                manager.authorizer.getToken()
                val preview = manager.preview()
                if (preview.matches.isEmpty()) {
                    resolveConflicts(preview, emptyList())
                } else {
                    chooseMatches(preview)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SignInRequiredException) {
                val intent = e.intent
                if (intent == null) {
                    showFailure(e)
                } else {
                    signInLauncher.launch(IntentSenderRequest.Builder(intent.intentSender).build())
                }
            } catch (e: Exception) {
                showFailure(e)
            } finally {
                refreshLayout.isRefreshing = false
            }
        }
    }

    private fun chooseMatches(preview: SyncPreview) {
        val names = preview.matches.map { it.name }.toTypedArray()
        val checked = BooleanArray(names.size) { true }
        AlertDialog.Builder(activity)
            .setTitle(R.string.sync_matches_title)
            .setMultiChoiceItems(names, checked) { _, which, isChecked -> checked[which] = isChecked }
            .setPositiveButton(R.string.sync_continue) { _, _ ->
                launchConnection { resolveConflicts(preview, preview.matches.filterIndexed { i, _ -> checked[i] }) }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
            .dismissCurrentAndShow()
    }

    private suspend fun resolveConflicts(preview: SyncPreview, matches: List<HabitMatch>) {
        val count = manager.countConflictingDays(preview, matches)
        if (count == 0) {
            enable(preview, matches, preferLocal = false)
            return
        }
        activity.showChoiceDialog(
            title = activity.getString(R.string.sync_conflicts_title),
            message = activity.resources.getQuantityString(R.plurals.sync_conflicts_message, count, count),
            choices = listOf(
                Choice(activity.getString(R.string.sync_this_device)),
                Choice(activity.getString(R.string.sync_other_device))
            )
        ) { which ->
            launchConnection { enable(preview, matches, preferLocal = which == 0) }
        }
    }

    private suspend fun enable(preview: SyncPreview, matches: List<HabitMatch>, preferLocal: Boolean) {
        manager.enable(preview, matches, preferLocal)
        activity.showMessage(activity.getString(R.string.sync_enabled))
    }

    private fun launchConnection(block: suspend () -> Unit) {
        scope.launch {
            refreshLayout.isRefreshing = true
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showFailure(e)
            } finally {
                refreshLayout.isRefreshing = false
            }
        }
    }

    /** Google only accepts the developer's own account. */
    private fun showNotPublic() {
        AlertDialog.Builder(activity)
            .setTitle(R.string.sync_not_public_title)
            .setMessage(R.string.sync_not_public)
            .setPositiveButton(android.R.string.ok, null)
            .setNeutralButton(R.string.sync_contact) { _, _ -> contactDeveloper() }
            .create()
            .dismissCurrentAndShow()
    }

    private fun contactDeveloper() {
        val uri = Uri.parse(activity.getString(R.string.sync_contact_uri))
        activity.startActivitySafely(Intent(Intent.ACTION_VIEW, uri))
    }

    private fun showFailure(e: Exception) {
        val status = manager.statusOf(e)
        val message = when (status) {
            SyncStatus.OFFLINE -> activity.getString(R.string.sync_connect_offline)
            SyncStatus.APP_UPDATE_REQUIRED -> activity.getString(R.string.sync_status_app_update)
            else -> activity.getString(R.string.sync_connect_failed, manager.lastError)
        }
        AlertDialog.Builder(activity)
            .setTitle(R.string.sync)
            .setMessage(message)
            .setPositiveButton(android.R.string.ok, null)
            .apply {
                if (status == SyncStatus.FAILED || status == SyncStatus.SIGN_IN_REQUIRED) {
                    setNeutralButton(R.string.sync_contact) { _, _ -> contactDeveloper() }
                }
            }
            .create()
            .dismissCurrentAndShow()
    }

    companion object {
        private const val POLLING = 60_000L
        private const val POLLING_OFFLINE = 15_000L
    }
}
