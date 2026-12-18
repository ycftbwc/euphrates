package org.schabi.newpipe.euphrates.download

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.preference.PreferenceManager
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.schedulers.Schedulers
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.settings.NewPipeSettings
import org.schabi.newpipe.streams.io.StoredDirectoryHelper
import org.schabi.newpipe.util.ExtractorHelper
import org.schabi.newpipe.util.FilenameUtils
import org.schabi.newpipe.util.ListHelper
import us.shandian.giga.get.MissionRecoveryInfo
import us.shandian.giga.postprocessing.Postprocessing
import us.shandian.giga.service.DownloadManager
import us.shandian.giga.service.DownloadManagerService

object PlaylistDownloadHelper {
    @JvmStatic
    fun showDownloadPlaylistDialog(
        context: Context,
        items: List<StreamInfoItem>,
        disposables: CompositeDisposable
    ) {
        if (items.isEmpty()) return
        val modes = arrayOf(
            "Audio only (best quality)",
            "Video (preferred default quality)"
        )
        AlertDialog.Builder(context)
            .setTitle("${context.getString(R.string.euphrates_playlist_download_all)} (${items.size})")
            .setItems(modes) { _, which ->
                val audioOnly = (which == 0)
                enqueuePlaylist(context, items, audioOnly, disposables)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun enqueuePlaylist(
        context: Context,
        items: List<StreamInfoItem>,
        audioOnly: Boolean,
        disposables: CompositeDisposable
    ) {
        val dir = resolveTargetDirectory(context, audioOnly)
        if (dir == null) {
            Toast.makeText(context, R.string.no_dir_yet, Toast.LENGTH_LONG).show()
            return
        }
        val queued = AtomicInteger(0)
        val appCtx = context.applicationContext
        val disposable = Observable.fromIterable(items)
            .concatMapSingle { item ->
                ExtractorHelper.getStreamInfo(item.serviceId, item.url, false)
                    .subscribeOn(Schedulers.io())
                    .map { info -> enqueueSingle(appCtx, dir, info, audioOnly) }
                    .onErrorReturnItem(false)
            }
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe({ ok ->
                if (ok) queued.incrementAndGet()
            }, {
                Toast.makeText(appCtx, R.string.general_error, Toast.LENGTH_SHORT).show()
            }, {
                Toast.makeText(
                    appCtx,
                    appCtx.getString(R.string.euphrates_download_started_count, queued.get()),
                    Toast.LENGTH_LONG
                ).show()
            })
        disposables.add(disposable)
    }

    private fun resolveTargetDirectory(context: Context, audioOnly: Boolean): StoredDirectoryHelper? {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val key = context.getString(
            if (audioOnly) R.string.download_path_audio_key else R.string.download_path_video_key
        )
        val tag = if (audioOnly) DownloadManager.TAG_AUDIO else DownloadManager.TAG_VIDEO
        val saved = prefs.getString(key, null)
        if (!saved.isNullOrBlank()) {
            runCatching {
                return StoredDirectoryHelper(context, Uri.parse(saved), tag)
            }
        }
        val fallbackDir: File = NewPipeSettings.getDir(
            if (audioOnly) Environment.DIRECTORY_MUSIC else Environment.DIRECTORY_MOVIES
        )
        fallbackDir.mkdirs()
        return runCatching {
            StoredDirectoryHelper(context, Uri.fromFile(fallbackDir), tag)
        }.getOrNull()
    }

    private fun enqueueSingle(
        context: Context,
        dir: StoredDirectoryHelper,
        info: StreamInfo,
        audioOnly: Boolean
    ): Boolean {
        return runCatching {
            val cleanTitle = FilenameUtils.createFilename(context, info.name ?: "stream")
            if (audioOnly) {
                val audioList = ListHelper.getFilteredAudioStreams(context, info.audioStreams)
                val candidates = audioList.ifEmpty { info.audioStreams }
                val bestIdx = ListHelper.getDefaultAudioFormat(context, candidates)
                val stream = candidates.getOrNull(bestIdx) ?: candidates.firstOrNull() ?: return false
                if (stream.deliveryMethod != DeliveryMethod.PROGRESSIVE_HTTP) return false
                val fmt = stream.format
                val ext = fmt?.suffix ?: "m4a"
                val mime = fmt?.mimeType ?: "audio/mp4"
                val file = dir.createUniqueFile("$cleanTitle.$ext", mime) ?: return false
                val psName = when (fmt) {
                    MediaFormat.M4A -> Postprocessing.ALGORITHM_M4A_NO_DASH
                    MediaFormat.WEBMA_OPUS -> Postprocessing.ALGORITHM_OGG_FROM_WEBM_DEMUXER
                    else -> null
                }
                DownloadManagerService.startMission(
                    context,
                    arrayOf(stream.content),
                    file,
                    'a',
                    3,
                    info,
                    psName,
                    null,
                    0L,
                    arrayListOf(MissionRecoveryInfo(stream))
                )
                true
            } else {
                val videoList = ListHelper.getSortedStreamVideosList(context, info.videoStreams, null, false, false)
                val stream = videoList.firstOrNull() ?: info.videoStreams.firstOrNull() ?: return false
                if (stream.deliveryMethod != DeliveryMethod.PROGRESSIVE_HTTP) return false
                val fmt = stream.format
                val ext = fmt?.suffix ?: "mp4"
                val mime = fmt?.mimeType ?: "video/mp4"
                val file = dir.createUniqueFile("$cleanTitle.$ext", mime) ?: return false
                DownloadManagerService.startMission(
                    context,
                    arrayOf(stream.content),
                    file,
                    'v',
                    3,
                    info,
                    null,
                    null,
                    0L,
                    arrayListOf(MissionRecoveryInfo(stream))
                )
                true
            }
        }.getOrDefault(false)
    }
}
