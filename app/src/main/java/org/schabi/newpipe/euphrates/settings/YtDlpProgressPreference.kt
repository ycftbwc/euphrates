package org.schabi.newpipe.euphrates.settings

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.widget.ProgressBar
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.disposables.Disposable
import org.schabi.newpipe.R
import org.schabi.newpipe.euphrates.ytdlp.YtDlpEngine
import org.schabi.newpipe.euphrates.ytdlp.YtDlpPhase
import org.schabi.newpipe.euphrates.ytdlp.YtDlpProgress

class YtDlpProgressPreference @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : Preference(context, attrs, defStyleAttr) {

    private var disposable: Disposable? = null
    private var progressBar: ProgressBar? = null
    private var latest: YtDlpProgress = YtDlpEngine.currentProgress()

    init {
        layoutResource = R.layout.euphrates_pref_ytdlp_progress
        isSelectable = false
    }

    override fun onAttached() {
        super.onAttached()
        disposable?.dispose()
        disposable = YtDlpEngine.observeProgress()
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe({ p ->
                latest = p
                bindProgress(p)
            }, { })
    }

    override fun onDetached() {
        disposable?.dispose()
        disposable = null
        super.onDetached()
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        progressBar = holder.findViewById(R.id.euphrates_ytdlp_progress_bar) as? ProgressBar
        bindProgress(latest)
    }

    private fun bindProgress(p: YtDlpProgress) {
        val active = p.phase == YtDlpPhase.CHECKING_UPDATE ||
            p.phase == YtDlpPhase.DOWNLOADING_UPDATE
        summary = if (p.phase == YtDlpPhase.READY) {
            "Ready · ${YtDlpEngine.getRuntimeSummary(context)}"
        } else {
            p.detail
        }
        val bar = progressBar ?: return
        if (active) {
            bar.visibility = View.VISIBLE
            bar.isIndeterminate = p.phase == YtDlpPhase.CHECKING_UPDATE ||
                (p.phase == YtDlpPhase.DOWNLOADING_UPDATE && p.totalBytes <= 0L)
            if (!bar.isIndeterminate) {
                bar.progress = p.percent
            }
        } else {
            bar.visibility = View.GONE
        }
    }
}
