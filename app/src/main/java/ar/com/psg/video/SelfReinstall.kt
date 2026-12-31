package ar.com.psg.video

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File

internal const val REINSTALL_REQUEST = 40
private const val APK_TYPE = "application/vnd.android.package-archive"

/** Only a single-file install can be reinstalled from its own APK; with splits base.apk alone would not install. */
internal fun canSelfReinstall(splits: Array<String>?) = splits.isNullOrEmpty()

internal fun Context.canSelfReinstallNow() = canSelfReinstall(applicationInfo.splitSourceDirs)

/** Copies the APK this app is running from to the cache, where the system installer can read it. Call off the main thread. */
internal fun Context.copyOwnApk(): File {
    val dir = File(cacheDir, "reinstall").apply { mkdirs() }
    return File(applicationInfo.sourceDir).copyTo(File(dir, "AA-STREAM.apk"), overwrite = true)
}

/**
 * Reinstalls the same APK over itself (data is kept) so that the recorded installer is the one Android Auto accepts,
 * as AAAI does. The system installer asks for the "install unknown apps" permission itself when it is missing.
 */
@Suppress("DEPRECATION")
internal fun Activity.openReinstall(apk: File) = startActivityForResult(
    Intent(Intent.ACTION_INSTALL_PACKAGE)
        .setDataAndType(FileProvider.getUriForFile(this, "$packageName.files", apk), APK_TYPE)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        .putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
        .putExtra(Intent.EXTRA_INSTALLER_PACKAGE_NAME, "com.android.vending"),
    REINSTALL_REQUEST
)
