package com.looker.droidify.installer.installers.dhizuku

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.looker.droidify.utility.common.SdkCheck
import com.looker.droidify.utility.common.extension.getPackageInfoCompat
import com.rosan.dhizuku.api.Dhizuku
import com.rosan.dhizuku.api.DhizukuRequestPermissionListener
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

const val DHIZUKU_PACKAGE_NAME = "com.rosan.dhizuku"

private const val DHIZUKU_PERMISSION_TIMEOUT_MS = 30_000L

/**
 * Dhizuku's privileged install path relies on hidden PackageInstaller constructors and on
 * android.content.IIntentSender, which is only reachable with the Android O+ layout used by
 * the AIDL declaration shipped with this app.
 */
fun isDhizukuSupported(): Boolean = SdkCheck.isOreo

fun isDhizukuInstalled(context: Context): Boolean =
    context.packageManager.getPackageInfoCompat(DHIZUKU_PACKAGE_NAME) != null

fun isDhizukuAvailable(context: Context): Boolean {
    if (!isDhizukuSupported() || !isDhizukuInstalled(context)) return false
    val appContext = context.applicationContext ?: context
    return runCatching { Dhizuku.init(appContext) && Dhizuku.isAvailable() }.getOrDefault(false)
}

fun isDhizukuGranted(): Boolean =
    runCatching { Dhizuku.isPermissionGranted() }.getOrDefault(false)

fun isDhizukuReady(context: Context): Boolean =
    isDhizukuAvailable(context) && isDhizukuGranted()

/**
 * Requests the Dhizuku API permission. Returns true when it is granted (or was already granted).
 * Safe to call from the main thread: Dhizuku shows its own permission dialog.
 */
suspend fun requestDhizukuPermission(context: Context): Boolean {
    if (!isDhizukuAvailable(context)) return false
    if (isDhizukuGranted()) return true
    return withTimeoutOrNull(DHIZUKU_PERMISSION_TIMEOUT_MS) {
        suspendCancellableCoroutine { continuation ->
            val listener = object : DhizukuRequestPermissionListener() {
                override fun onRequestPermission(grantResult: Int) {
                    if (continuation.isActive) {
                        continuation.resume(grantResult == PackageManager.PERMISSION_GRANTED)
                    }
                }
            }
            runCatching { Dhizuku.requestPermission(listener) }
                .onFailure {
                    if (continuation.isActive) continuation.resume(false)
                }
        }
    } ?: false
}

fun launchDhizuku(context: Context) {
    val intent = context.packageManager.getLaunchIntentForPackage(DHIZUKU_PACKAGE_NAME) ?: return
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}
