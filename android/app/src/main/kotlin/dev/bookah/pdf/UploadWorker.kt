package dev.bookah.pdf

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dev.bookah.pdf.data.CloudFiles
import dev.bookah.pdf.data.Upload
import java.util.concurrent.TimeUnit

/** Sends one waiting PDF to Nextcloud. A connection is not enough to reach it (VPN off, server asleep), so it tries again until it is answered. */
class UploadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext.app
        val finished = app.uploads.run(inputData.getString("id")!!, app.account.current(), app.library::file) { CloudFiles(app.http, it) }
        return if (finished) Result.success() else Result.retry()
    }

    companion object {
        /** Not for the main thread. A send that is running is left alone; one that is only waiting for its next try starts now. */
        fun start(context: Context, uploads: List<Upload>) {
            val wm = WorkManager.getInstance(context)
            for (u in uploads) {
                val name = "upload-${u.id}"
                if (wm.getWorkInfosForUniqueWork(name).get().any { it.state == WorkInfo.State.RUNNING }) continue
                val req = OneTimeWorkRequestBuilder<UploadWorker>().setInputData(workDataOf("id" to u.id))
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .setBackoffCriteria(BackoffPolicy.LINEAR, 1, TimeUnit.MINUTES).build()
                wm.enqueueUniqueWork(name, ExistingWorkPolicy.REPLACE, req)
            }
        }
    }
}
