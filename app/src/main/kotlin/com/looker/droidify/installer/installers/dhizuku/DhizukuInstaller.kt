package com.looker.droidify.installer.installers.dhizuku

import android.content.Context
import android.content.IIntentReceiver
import android.content.IIntentSender
import android.content.Intent
import android.content.IntentSender
import android.content.pm.IPackageInstaller
import android.content.pm.IPackageInstallerSession
import android.content.pm.IPackageManager
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.pm.VersionedPackage
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.IInterface
import android.os.Process
import android.os.ServiceManager
import android.util.Log
import com.looker.droidify.data.model.PackageName
import com.looker.droidify.installer.installers.Installer
import com.looker.droidify.installer.installers.uninstallPackage
import com.looker.droidify.installer.model.InstallItem
import com.looker.droidify.installer.model.InstallState
import com.looker.droidify.utility.common.cache.Cache
import com.rosan.dhizuku.api.Dhizuku
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Installs and uninstalls packages with the device owner identity shared by Dhizuku.
 *
 * The platform [PackageInstaller] is created reflectively around the IPackageInstaller binder
 * obtained through [Dhizuku.binderWrapper], and every session binder is wrapped the same way.
 * This makes the system see Dhizuku (the device owner) as the caller, which is what allows
 * silent installs.
 *
 * Modelled after InstallerX's Dhizuku backend (GPL-3.0).
 */
class DhizukuInstaller(private val context: Context) : Installer {

    companion object {
        private const val TAG = "DhizukuInstaller"
        private const val INSTALL_TIMEOUT_MS = 2 * 60 * 1000L
        private const val UNINSTALL_TIMEOUT_MS = 60 * 1000L

        // PackageManager.INSTALL_REPLACE_EXISTING, hidden from the public SDK.
        private const val INSTALL_REPLACE_EXISTING = 0x00000002

        // UserHandle.PER_USER_RANGE, hidden from the public SDK.
        private const val PER_USER_RANGE = 100000
    }

    override suspend fun install(installItem: InstallItem): InstallState {
        if (!isDhizukuReady(context)) {
            Log.w(TAG, "Dhizuku is unavailable or its permission is not granted")
            return InstallState.Failed
        }
        val file = Cache.getReleaseFile(context, installItem.installFileName)
        val fileSize = try {
            file.length()
        } catch (e: SecurityException) {
            Log.e(TAG, "Security manager denied access to ${file.path}", e)
            return InstallState.Failed
        }
        if (fileSize <= 0L) {
            Log.e(TAG, "File is not valid: ${file.path}")
            return InstallState.Failed
        }

        return try {
            val installerPackageName = Dhizuku.getOwnerPackageName()
            val packageInstaller = createPackageInstaller(installerPackageName)
            val params = PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL,
            ).apply {
                setAppPackageName(installItem.packageName.name)
                addInstallFlags(INSTALL_REPLACE_EXISTING)
            }
            val sessionId = packageInstaller.createSession(params)
            val session = packageInstaller.openSession(sessionId)
            try {
                wrapSession(session)
                file.inputStream().use { input ->
                    session.openWrite("base.apk", 0L, fileSize).use { output ->
                        input.copyTo(output)
                        session.fsync(output)
                    }
                }
                val receiver = LocalIntentReceiver()
                session.commit(receiver.getIntentSender())
                val result = receiver.getResult(INSTALL_TIMEOUT_MS)
                if (result == null) {
                    Log.e(TAG, "Timed out waiting for install result of session $sessionId")
                    abandonQuietly(session)
                    InstallState.Failed
                } else {
                    val status = result.getIntExtra(
                        PackageInstaller.EXTRA_STATUS,
                        PackageInstaller.STATUS_FAILURE,
                    )
                    if (status == PackageInstaller.STATUS_SUCCESS) {
                        InstallState.Installed
                    } else {
                        Log.e(
                            TAG,
                            "Install failed for ${installItem.packageName.name}: status=$status message=" +
                                result.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE),
                        )
                        InstallState.Failed
                    }
                }
            } catch (e: CancellationException) {
                abandonQuietly(session)
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Install failed for ${installItem.packageName.name}", e)
                abandonQuietly(session)
                InstallState.Failed
            } finally {
                runCatching { session.close() }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Install failed for ${installItem.packageName.name}", e)
            InstallState.Failed
        }
    }

    override suspend fun uninstall(packageName: PackageName) {
        if (!isDhizukuReady(context)) {
            context.uninstallPackage(packageName)
            return
        }
        val uninstalled = try {
            uninstallSilently(packageName.name)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Uninstall failed for ${packageName.name}", e)
            false
        }
        if (!uninstalled) {
            // Fall back to the system uninstall confirmation when Dhizuku cannot uninstall silently.
            context.uninstallPackage(packageName)
        }
    }

    private suspend fun uninstallSilently(packageName: String): Boolean {
        val packageInstaller = resolvePackageInstallerBinder()
        val receiver = LocalIntentReceiver()
        packageInstaller.uninstall(
            VersionedPackage(packageName, PackageManager.VERSION_CODE_HIGHEST),
            Dhizuku.getOwnerPackageName(),
            0,
            receiver.getIntentSender(),
            currentUserId(),
        )
        val result = receiver.getResult(UNINSTALL_TIMEOUT_MS)
        if (result == null) {
            Log.e(TAG, "Timed out waiting for uninstall result of $packageName")
            return false
        }
        val status = result.getIntExtra(
            PackageInstaller.EXTRA_STATUS,
            PackageInstaller.STATUS_FAILURE,
        )
        if (status == PackageInstaller.STATUS_SUCCESS) return true
        Log.e(
            TAG,
            "Uninstall failed for $packageName: status=$status message=" +
                result.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE),
        )
        return false
    }

    private fun currentUserId(): Int = Process.myUid() / PER_USER_RANGE

    private fun abandonQuietly(session: PackageInstaller.Session) {
        runCatching { session.abandon() }
            .onFailure { Log.w(TAG, "Failed to abandon session", it) }
    }

    private fun resolvePackageInstallerBinder(): IPackageInstaller {
        val packageBinder = ServiceManager.getService("package")
            ?: error("package service is not available")
        val packageManager = IPackageManager.Stub.asInterface(
            Dhizuku.binderWrapper(packageBinder),
        )
        val installer = packageManager.getPackageInstaller()
            ?: error("package installer is not available")
        return IPackageInstaller.Stub.asInterface(Dhizuku.binderWrapper(installer.asBinder()))
    }

    private fun createPackageInstaller(installerPackageName: String): PackageInstaller {
        val installer = resolvePackageInstallerBinder()
        val userId = currentUserId()
        val constructor = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PackageInstaller::class.java.getDeclaredConstructor(
                IPackageInstaller::class.java,
                String::class.java,
                String::class.java,
                Int::class.javaPrimitiveType,
            ).apply { isAccessible = true }
        } else {
            PackageInstaller::class.java.getDeclaredConstructor(
                IPackageInstaller::class.java,
                String::class.java,
                Int::class.javaPrimitiveType,
            ).apply { isAccessible = true }
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            constructor.newInstance(installer, installerPackageName, null, userId) as PackageInstaller
        } else {
            constructor.newInstance(installer, installerPackageName, userId) as PackageInstaller
        }
    }

    /**
     * Replaces the session's internal binder with one forwarded through Dhizuku, so that
     * openWrite/fsync/commit run with the device owner identity as well.
     */
    private fun wrapSession(session: PackageInstaller.Session) {
        val field = PackageInstaller.Session::class.java.getDeclaredField("mSession")
        field.isAccessible = true
        val original = field.get(session) as IInterface
        val wrapped = IPackageInstallerSession.Stub.asInterface(
            Dhizuku.binderWrapper(original.asBinder()),
        )
        field.set(session, wrapped)
    }
}

@Suppress("DEPRECATION")
private fun PackageInstaller.SessionParams.addInstallFlags(flags: Int) {
    val field = PackageInstaller.SessionParams::class.java.getDeclaredField("installFlags")
    field.isAccessible = true
    field.setInt(this, field.getInt(this) or flags)
}

/**
 * A local [IntentSender] that collects the asynchronous result of a PackageInstaller call.
 * The framework delivers the result through [IIntentSender.send] unless a user action is required.
 */
private class LocalIntentReceiver {

    private val result = CompletableDeferred<Intent>()

    private val localSender = object : IIntentSender.Stub() {
        override fun send(
            code: Int,
            intent: Intent?,
            resolvedType: String?,
            whitelistToken: IBinder?,
            finishedReceiver: IIntentReceiver?,
            requiredPermission: String?,
            options: Bundle?,
        ) {
            if (intent != null) result.complete(intent)
        }
    }

    fun getIntentSender(): IntentSender {
        val constructor = IntentSender::class.java.getDeclaredConstructor(
            IIntentSender::class.java,
        )
        constructor.isAccessible = true
        return constructor.newInstance(localSender) as IntentSender
    }

    suspend fun getResult(timeoutMs: Long): Intent? = withTimeoutOrNull(timeoutMs) {
        result.await()
    }
}
