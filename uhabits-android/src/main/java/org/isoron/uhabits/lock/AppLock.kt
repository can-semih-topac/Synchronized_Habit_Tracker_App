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
package org.isoron.uhabits.lock

import android.app.Activity
import android.app.Application
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import org.isoron.uhabits.R
import org.isoron.uhabits.core.preferences.Preferences

/**
 * Hides the screens of the app until the user is recognized by the device, either by fingerprint,
 * by face, or by the PIN, pattern or password of the device.
 */
class AppLock(
    private val preferences: Preferences,
    private val canAuthenticate: (Activity) -> Boolean = {
        BiometricManager.from(it).canAuthenticate(AUTHENTICATORS) == BiometricManager.BIOMETRIC_SUCCESS
    },
    private val clock: () -> Long = { SystemClock.elapsedRealtime() }
) : Application.ActivityLifecycleCallbacks {

    private var isUnlocked = false
    private var hasRefused = false
    private var visibleCount = 0
    private var hiddenSince = 0L

    override fun onActivityStarted(activity: Activity) {
        if (visibleCount == 0 && clock() - hiddenSince > GRACE_PERIOD) isUnlocked = false
        visibleCount++
        update(activity)
    }

    override fun onActivityResumed(activity: Activity) {
        update(activity)
        if (isLocked(activity) && !hasRefused) authenticate(activity as AppCompatActivity)
    }

    override fun onActivityStopped(activity: Activity) {
        visibleCount--
        if (visibleCount > 0) return
        hiddenSince = clock()
        hasRefused = false
    }

    private fun isLocked(activity: Activity) = activity is AppCompatActivity &&
        preferences.isAppLockEnabled && !isUnlocked && canAuthenticate(activity)

    private fun update(activity: Activity) {
        if (activity !is AppCompatActivity) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // Do not show the habits in the list of recent apps
            activity.setRecentsScreenshotEnabled(!preferences.isAppLockEnabled)
        }
        val root = activity.window.decorView as ViewGroup
        val cover = root.findViewById<LockView>(R.id.appLock)
        if (!isLocked(activity)) {
            root.removeView(cover)
        } else if (cover == null) {
            val view = LockView(activity) { authenticate(activity) }
            root.addView(view, MATCH_PARENT, MATCH_PARENT)
        }
    }

    private fun authenticate(activity: AppCompatActivity) {
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                isUnlocked = true
                update(activity)
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                // The user can try again by touching the button
                hasRefused = true
            }
        }
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(activity.getString(R.string.app_lock_prompt))
            .setAllowedAuthenticators(AUTHENTICATORS)
            .setConfirmationRequired(false)
            .build()
        BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), callback).authenticate(info)
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit

    companion object {
        private const val AUTHENTICATORS = BIOMETRIC_WEAK or DEVICE_CREDENTIAL

        /** For how long the user may leave the app without having to unlock it again. */
        private const val GRACE_PERIOD = 60_000L
    }
}
