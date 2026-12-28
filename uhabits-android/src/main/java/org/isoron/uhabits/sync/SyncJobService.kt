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

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import org.isoron.uhabits.HabitsApplication
import java.util.concurrent.TimeUnit

/** Synchronizes while the app is closed, whenever there is a connection. */
class SyncJobService : JobService() {
    private val job = SupervisorJob()
    private val scope = CoroutineScope(Dispatchers.Main + job)

    override fun onStartJob(params: JobParameters): Boolean {
        val manager = (application as HabitsApplication).component.syncManager
        if (!manager.isEnabled) return false
        scope.launch {
            manager.sync()
            jobFinished(params, params.jobId == ONCE_ID && manager.status == SyncStatus.OFFLINE)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        job.cancelChildren()
        return true
    }

    companion object {
        private const val PERIODIC_ID = 1001
        private const val ONCE_ID = 1002

        fun schedulePeriodic(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            if (scheduler.getPendingJob(PERIODIC_ID) != null) return
            scheduler.schedule(
                builder(context, PERIODIC_ID)
                    .setPeriodic(TimeUnit.HOURS.toMillis(1))
                    .setPersisted(true)
                    .build()
            )
        }

        fun scheduleOnce(context: Context) {
            context.getSystemService(JobScheduler::class.java).schedule(
                builder(context, ONCE_ID)
                    .setMinimumLatency(TimeUnit.SECONDS.toMillis(15))
                    .setPersisted(true)
                    .build()
            )
        }

        fun cancelOnce(context: Context) =
            context.getSystemService(JobScheduler::class.java).cancel(ONCE_ID)

        fun cancelAll(context: Context) {
            cancelOnce(context)
            context.getSystemService(JobScheduler::class.java).cancel(PERIODIC_ID)
        }

        private fun builder(context: Context, id: Int) =
            JobInfo.Builder(id, ComponentName(context, SyncJobService::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
    }
}
