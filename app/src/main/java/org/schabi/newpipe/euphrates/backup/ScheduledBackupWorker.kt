package org.schabi.newpipe.euphrates.backup

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.preference.PreferenceManager
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.euphrates.settings.EuphratesPrefs
import org.schabi.newpipe.settings.export.BackupFileLocator
import org.schabi.newpipe.settings.export.ImportExportManager
import org.schabi.newpipe.streams.io.StoredFileHelper

class ScheduledBackupWorker(
    context: Context,
    params: WorkerParameters
) : Worker(context, params) {
    override fun doWork(): Result {
        val outcome = runBackupNow(applicationContext)
        return if (outcome.isSuccess) Result.success() else Result.retry()
    }

    companion object {
        private const val WORK_NAME = "euphrates_scheduled_backup"

        @JvmStatic
        fun syncSchedule(context: Context) {
            val wm = WorkManager.getInstance(context.applicationContext)
            if (!EuphratesPrefs.isScheduledBackupEnabled(context) ||
                EuphratesPrefs.getBackupFolderUri(context).isBlank()
            ) {
                wm.cancelUniqueWork(WORK_NAME)
                return
            }
            val days = EuphratesPrefs.getBackupIntervalDays(context).toLong()
            val req = PeriodicWorkRequestBuilder<ScheduledBackupWorker>(days, TimeUnit.DAYS)
                .build()
            wm.enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                req
            )
        }

        @JvmStatic
        fun runBackupNow(context: Context): kotlin.Result<String> = runCatching {
            val folderUriStr = EuphratesPrefs.getBackupFolderUri(context)
            require(folderUriStr.isNotBlank()) { "Backup folder not set" }
            val tree = DocumentFile.fromTreeUri(context, Uri.parse(folderUriStr))
                ?: error("Invalid backup folder URI")
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val filename = "EuphratesData-$stamp.zip"
            val doc = tree.createFile("application/zip", filename)
                ?: error("Cannot create backup file in folder")

            NewPipeDatabase.checkpoint()
            val manager = ImportExportManager(BackupFileLocator(context))
            val prefs = PreferenceManager.getDefaultSharedPreferences(context)
            val helper = StoredFileHelper(context, doc.uri, "application/zip")
            manager.exportDatabase(prefs, helper)

            pruneOldBackups(tree, EuphratesPrefs.getBackupRetentionCount(context))
            filename
        }

        private fun pruneOldBackups(tree: DocumentFile, maxKeep: Int) {
            val backups = tree.listFiles()
                .filter { it.isFile && it.name?.startsWith("EuphratesData-") == true }
                .sortedByDescending { it.name.orEmpty() }
            if (backups.size > maxKeep) {
                backups.drop(maxKeep).forEach { it.delete() }
            }
        }
    }
}
