package org.schabi.newpipe.euphrates.ytdlp

import android.app.Activity
import android.view.View
import com.google.android.material.snackbar.Snackbar
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.disposables.Disposable
import java.util.WeakHashMap

object YtDlpProgressUiHelper {
    private val disposables = WeakHashMap<Activity, Disposable>()
    private val snackbars = WeakHashMap<Activity, Snackbar>()

    @JvmStatic
    fun attach(activity: Activity, rootView: View?) {
        if (rootView == null) return
        disposables.remove(activity)?.dispose()
        val d = YtDlpEngine.observeProgress()
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe({ p ->
                val active = p.phase == YtDlpPhase.UNPACKING_PYTHON ||
                    p.phase == YtDlpPhase.UNPACKING_YTDLP ||
                    p.phase == YtDlpPhase.UNPACKING_FFMPEG ||
                    p.phase == YtDlpPhase.UNPACKING_ARIA2C ||
                    p.phase == YtDlpPhase.CHECKING_UPDATE ||
                    p.phase == YtDlpPhase.DOWNLOADING_UPDATE
                if (active) {
                    val msg = "yt-dlp: ${p.detail}"
                    val existing = snackbars[activity]
                    if (existing != null && existing.isShownOrQueued) {
                        existing.setText(msg)
                    } else {
                        val sb = Snackbar.make(rootView, msg, Snackbar.LENGTH_INDEFINITE)
                        snackbars[activity] = sb
                        sb.show()
                    }
                } else {
                    snackbars.remove(activity)?.dismiss()
                }
            }, { })
        disposables[activity] = d
    }

    @JvmStatic
    fun detach(activity: Activity) {
        disposables.remove(activity)?.dispose()
        snackbars.remove(activity)?.dismiss()
    }
}
