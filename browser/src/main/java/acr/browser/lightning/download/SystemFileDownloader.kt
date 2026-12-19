package acr.browser.lightning.download

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import javax.inject.Inject

/**
 * Hands every download to the built-in AB Download Manager screens of this same app.
 */
class SystemFileDownloader @Inject constructor(
    private val application: Application
) : FileDownloader {

    override suspend fun download(pendingDownload: PendingDownload) {
        openExternally(application, pendingDownload.url)
    }

    companion object {
        private const val ADD_DOWNLOAD = "com.abdownloadmanager.android.pages.add.AddDownloadActivity"
        private const val DM_MAIN = "com.abdownloadmanager.android.ui.MainActivity"

        fun openExternally(context: Context, url: String) {
            val ok = runCatching {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(url))
                        .setClassName(context.packageName, ADD_DOWNLOAD)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }.isSuccess
            if (!ok) runCatching {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }

        fun openDownloadManager(context: Context) {
            runCatching {
                context.startActivity(
                    Intent().setClassName(context.packageName, DM_MAIN)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
    }
}
