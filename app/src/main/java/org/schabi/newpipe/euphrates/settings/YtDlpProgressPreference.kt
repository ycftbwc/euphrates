package org.schabi.newpipe.euphrates.settings

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.widget.ProgressBar
import android.widget.TextView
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
    defStyleAttr: Int = androidx.preference.R.attr.preferenceStyle
) : Preference(context, attrs, defStyleAttr) {

    private var disposable: Disposable? = null
    private var summaryView: TextView? = null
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
                bindViews(p)
            }, { })
    }

    override fun onDetached() {
        disposable?.dispose()
        disposable = null
        super.onDetached()
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        summaryView = holder.findViewById(android.R.id.summary) as? TextView
        progressBar = holder.findViewById(R.id.euphrates_ytdlp_progress_bar) as? ProgressBar
        bindViews(latest)
    }

    private fun bindViews(p: YtDlpProgress) {
        val active = p.phase == YtDlpPhase.CHECKING_UPDATE ||
            p.phase == YtDlpPhase.DOWNLOADING_UPDATE
        val text = if (p.phase == YtDlpPhase.READY) {
            val summary = runCatching { YtDlpEngine.getRuntimeSummary(context) }
                .getOrDefault("yt-dlp")
            "Ready · $summary"
        } else {
            p.detail
        }
        summaryView?.let { sv ->
            sv.text = text
            sv.visibility = if (text.isBlank()) View.GONE else View.VISIBLE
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
