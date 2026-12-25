package com.philkes.notallyx.utils.backup.drive

import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.philkes.notallyx.R
import com.philkes.notallyx.presentation.viewmodel.preference.StaticTextProvider
import java.io.IOException

/** @param isTemporary worth another attempt without the user doing anything */
enum class DriveProblem(override val textResId: Int, val isTemporary: Boolean = false) :
    StaticTextProvider {
    NONE(R.string.none),
    UNREACHABLE(R.string.drive_problem_unreachable, isTemporary = true),
    EXPORT_FAILED(R.string.drive_problem_export, isTemporary = true),
    SIGN_IN_REQUIRED(R.string.drive_problem_sign_in),
    STORAGE_FULL(R.string.drive_problem_storage_full),
    PASSWORD_MISSING(R.string.drive_problem_password_missing),
    PLAY_SERVICES_MISSING(R.string.drive_problem_play_services),
    APP_NOT_REGISTERED(R.string.drive_problem_app_not_registered),
    REFUSED(R.string.drive_problem_refused),
}

class DriveException(val problem: DriveProblem, cause: Throwable? = null) :
    Exception("Google Drive backup is not possible: $problem", cause)

private val RATE_LIMIT_REASONS =
    setOf("rateLimitExceeded", "userRateLimitExceeded", "sharingRateLimitExceeded")

fun Throwable.toDriveProblem(): DriveProblem =
    when (this) {
        is DriveException -> problem
        is DriveHttpException ->
            when {
                status == 401 -> DriveProblem.SIGN_IN_REQUIRED
                reason == "storageQuotaExceeded" -> DriveProblem.STORAGE_FULL
                reason in RATE_LIMIT_REASONS -> DriveProblem.UNREACHABLE
                status == 408 || status == 429 || status >= 500 -> DriveProblem.UNREACHABLE
                else -> DriveProblem.REFUSED
            }
        is ApiException ->
            when (statusCode) {
                CommonStatusCodes.NETWORK_ERROR,
                CommonStatusCodes.INTERNAL_ERROR,
                CommonStatusCodes.TIMEOUT,
                CommonStatusCodes.INTERRUPTED -> DriveProblem.UNREACHABLE
                CommonStatusCodes.SIGN_IN_REQUIRED,
                CommonStatusCodes.INVALID_ACCOUNT,
                CommonStatusCodes.RESOLUTION_REQUIRED -> DriveProblem.SIGN_IN_REQUIRED
                CommonStatusCodes.DEVELOPER_ERROR -> DriveProblem.APP_NOT_REGISTERED
                CommonStatusCodes.API_NOT_CONNECTED,
                ConnectionResult.SERVICE_MISSING,
                ConnectionResult.SERVICE_DISABLED,
                ConnectionResult.SERVICE_INVALID -> DriveProblem.PLAY_SERVICES_MISSING
                else -> DriveProblem.REFUSED
            }
        is IOException -> DriveProblem.UNREACHABLE
        else -> DriveProblem.REFUSED
    }
