package com.philkes.notallyx.utils.backup.drive

import android.accounts.Account
import android.content.Context
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.tasks.await

interface DriveAuthorization {
    /** @throws DriveException if the user has to sign in again */
    suspend fun accessToken(account: String): String

    /** Makes the next [accessToken] a fresh one, for tokens that Google no longer accepts. */
    suspend fun forgetToken(token: String)
}

/**
 * Access tokens come from the Google Play services on the device. They recognize the app by its
 * package name and signing certificate, so there is no client ID or secret in the app.
 */
class GoogleDriveAuthorization(private val context: Context) : DriveAuthorization {

    override suspend fun accessToken(account: String): String {
        val request = driveAuthorizationRequest { setAccount(Account(account, "com.google")) }
        val result = Identity.getAuthorizationClient(context).authorize(request).await()
        return result.accessToken?.takeUnless { result.hasResolution() }
            ?: throw DriveException(DriveProblem.SIGN_IN_REQUIRED)
    }

    override suspend fun forgetToken(token: String) {
        Identity.getAuthorizationClient(context)
            .clearToken(ClearTokenRequest.builder().setToken(token).build())
            .await()
    }
}

fun driveAuthorizationRequest(
    configure: AuthorizationRequest.Builder.() -> Unit
): AuthorizationRequest =
    AuthorizationRequest.builder()
        .setRequestedScopes(listOf(Scope(DRIVE_SCOPE)))
        .apply(configure)
        .build()
