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

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** The user must choose an account, or grant access to Google Drive, before proceeding. */
class SignInRequiredException(val intent: PendingIntent?) : Exception("Sign in required")

/** Obtains access to the app data folder of the user. */
class GoogleAuthorizer(private val context: Context) : TokenSource {
    private val client by lazy { Identity.getAuthorizationClient(context) }

    override suspend fun getToken(): String {
        val request = AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(SCOPE))).build()
        val result = client.authorize(request).await()
        if (result.hasResolution()) throw SignInRequiredException(result.pendingIntent)
        return result.accessToken ?: throw SignInRequiredException(null)
    }

    override suspend fun discardToken(token: String) {
        client.clearToken(ClearTokenRequest.builder().setToken(token).build()).await()
    }

    /** Checks the answer of the screen opened by [SignInRequiredException.intent]. */
    @Throws(ApiException::class)
    fun checkResult(data: Intent?) {
        client.getAuthorizationResultFromIntent(data)
    }

    private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { continuation ->
        addOnSuccessListener { continuation.resume(it) }
        addOnFailureListener { continuation.resumeWithException(translate(it)) }
    }

    private fun translate(e: Exception): Exception {
        val code = (e as? ApiException)?.statusCode
        return when (code) {
            CommonStatusCodes.NETWORK_ERROR, CommonStatusCodes.TIMEOUT -> IOException(e)
            CommonStatusCodes.SIGN_IN_REQUIRED -> SignInRequiredException(null)
            else -> e
        }
    }

    companion object {
        private const val SCOPE = "https://www.googleapis.com/auth/drive.appdata"
    }
}
