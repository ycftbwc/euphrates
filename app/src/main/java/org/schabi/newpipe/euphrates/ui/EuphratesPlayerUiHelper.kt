package org.schabi.newpipe.euphrates.ui

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RelativeLayout
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.schedulers.Schedulers
import java.util.WeakHashMap
import org.schabi.newpipe.R
import org.schabi.newpipe.euphrates.danmaku.DanmakuOverlayView
import org.schabi.newpipe.euphrates.playback.MusicPlayerModeHelper
import org.schabi.newpipe.euphrates.playback.PlayerGestureEnhancer
import org.schabi.newpipe.euphrates.playback.SleepTimerDialog
import org.schabi.newpipe.euphrates.ryd.RydClient
import org.schabi.newpipe.euphrates.settings.EuphratesPrefs
import org.schabi.newpipe.euphrates.sponsorblock.SkipDecision
import org.schabi.newpipe.euphrates.sponsorblock.SponsorBlockAction
import org.schabi.newpipe.euphrates.sponsorblock.SponsorBlockClient
import org.schabi.newpipe.euphrates.sponsorblock.SponsorBlockController
import org.schabi.newpipe.euphrates.sponsorblock.SponsorBlockSegment
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.ui.MainPlayerUi
import org.schabi.newpipe.player.ui.VideoPlayerUi
import org.schabi.newpipe.views.ChaptersSeekBar

object EuphratesPlayerUiHelper {
    private val controllers = WeakHashMap<VideoPlayerUi, PlayerRuntime>()
    private val mainHandler: Handler by lazy { Handler(Looper.getMainLooper()) }

    private const val MENU_ID_SLEEP_TIMER = 0x7E01
    private const val MENU_ID_MUSIC_MODE = 0x7E02

    private class PlayerRuntime(
        val sbController: SponsorBlockController,
        var sbPill: TextView? = null,
        var hudPill: TextView? = null,
        var lockButton: TextView? = null,
        var toolbarRow: LinearLayout? = null,
        var danmakuView: DanmakuOverlayView? = null,
        var gestureEnhancer: PlayerGestureEnhancer? = null,
        var lastFetchedUrl: String? = null,
        var sbPillAutoHideRunnable: Runnable? = null,
        val disposables: CompositeDisposable = CompositeDisposable()
    )

    private fun getOrCreate(playerUi: VideoPlayerUi): PlayerRuntime = synchronized(controllers) {
        controllers.getOrPut(playerUi) {
            val ctx = playerUi.player.context
            PlayerRuntime(
                sbController = SponsorBlockController { cat ->
                    val raw = EuphratesPrefs.getSponsorBlockCategoryAction(
                        ctx,
                        cat.apiKey,
                        cat.defaultAction.name
                    )
                    runCatching { SponsorBlockAction.valueOf(raw) }
                        .getOrDefault(cat.defaultAction)
                }
            )
        }
    }

    @JvmStatic
    fun getGestureEnhancer(playerUi: VideoPlayerUi): PlayerGestureEnhancer {
        val rt = getOrCreate(playerUi)
        rt.gestureEnhancer?.let { return it }
        ensurePlayerOverlays(playerUi, rt)
        val enhancer = PlayerGestureEnhancer(
            playerUi,
            onSeekPreview = { label -> showHud(rt, label) },
            onSpeedBoostLabel = { label -> showHud(rt, label) }
        )
        rt.gestureEnhancer = enhancer
        return enhancer
    }

    private fun showHud(rt: PlayerRuntime, label: String?) {
        mainHandler.post {
            val pill = rt.hudPill ?: return@post
            if (label.isNullOrBlank()) {
                pill.visibility = View.GONE
            } else {
                pill.text = label
                pill.visibility = View.VISIBLE
            }
        }
    }

    @JvmStatic
    fun onInitPlayerUi(playerUi: VideoPlayerUi) {
        val rt = getOrCreate(playerUi)
        ensurePlayerOverlays(playerUi, rt)
    }

    private fun ensurePlayerOverlays(playerUi: VideoPlayerUi, rt: PlayerRuntime) {
        val root = playerUi.binding.root
        if (root !is RelativeLayout) return
        val ctx = root.context
        val density = ctx.resources.displayMetrics.density

        if (rt.danmakuView == null && playerUi is MainPlayerUi) {
            val dv = DanmakuOverlayView(ctx)
            val lp = RelativeLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            root.addView(dv, 2.coerceAtMost(root.childCount), lp)
            rt.danmakuView = dv
        }

        if (rt.hudPill == null) {
            val hud = createPill(ctx, density, Color.argb(190, 20, 20, 20)).apply {
                textSize = 15f
                visibility = View.GONE
            }
            val lp = RelativeLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                addRule(RelativeLayout.CENTER_HORIZONTAL)
                topMargin = (28 * density).toInt()
            }
            root.addView(hud, lp)
            rt.hudPill = hud
        }

        if (rt.sbPill == null) {
            val sb = createPill(ctx, density, Color.argb(220, 24, 24, 24)).apply {
                visibility = View.GONE
            }
            val lp = RelativeLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                addRule(RelativeLayout.ALIGN_PARENT_END)
                addRule(RelativeLayout.ALIGN_PARENT_BOTTOM)
                marginEnd = (16 * density).toInt()
                bottomMargin = (68 * density).toInt()
            }
            root.addView(sb, lp)
            rt.sbPill = sb
        }

        if (rt.toolbarRow == null && playerUi is MainPlayerUi) {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val lockBtn = createCompactAction(ctx, density, "Lock") {
                val locked = getGestureEnhancer(playerUi).toggleScreenLock()
                playerUi.binding.playbackControlRoot.visibility =
                    if (locked) View.GONE else View.VISIBLE
                Toast.makeText(
                    ctx,
                    if (locked) R.string.euphrates_screen_locked else R.string.euphrates_screen_unlocked,
                    Toast.LENGTH_SHORT
                ).show()
            }
            val sleepBtn = createCompactAction(ctx, density, "Sleep") {
                SleepTimerDialog.show(ctx, playerUi.player)
            }
            val chatBtn = createCompactAction(ctx, density, "Chat") {
                val next = !EuphratesPrefs.isDanmakuEnabled(ctx)
                EuphratesPrefs.setDanmakuEnabled(ctx, next)
                rt.danmakuView?.visibility = if (next) View.VISIBLE else View.GONE
            }
            val musicBtn = createCompactAction(ctx, density, "Music") {
                playerUi.player.currentStreamInfo.ifPresent { info ->
                    MusicPlayerModeHelper.openInMusicMode(ctx, info)
                }
            }
            if (EuphratesPrefs.isScreenLockEnabled(ctx)) row.addView(lockBtn)
            row.addView(sleepBtn)
            row.addView(chatBtn)
            row.addView(musicBtn)

            val lp = RelativeLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                addRule(RelativeLayout.ALIGN_PARENT_START)
                addRule(RelativeLayout.ALIGN_PARENT_BOTTOM)
                marginStart = (12 * density).toInt()
                bottomMargin = (68 * density).toInt()
            }
            root.addView(row, lp)
            rt.toolbarRow = row
            rt.lockButton = lockBtn
        }
    }

    @JvmStatic
    fun onControlsVisibilityChanged(playerUi: VideoPlayerUi, visible: Boolean) {
        val rt = getOrCreate(playerUi)
        val locked = rt.gestureEnhancer?.isScreenLocked == true
        rt.toolbarRow?.visibility = if (visible || locked) View.VISIBLE else View.GONE
    }

    @JvmStatic
    fun onMetadataChanged(playerUi: VideoPlayerUi, info: StreamInfo) {
        val rt = getOrCreate(playerUi)
        ensurePlayerOverlays(playerUi, rt)

        val streamUrl = info.url
        if (streamUrl == rt.lastFetchedUrl) return
        rt.lastFetchedUrl = streamUrl
        rt.sbController.setSegments(emptyList())
        applySeekBarSegments(playerUi, emptyList())
        hideSbPill(rt)

        val ctx = playerUi.player.context
        if (EuphratesPrefs.isSponsorBlockEnabled(ctx)) {
            rt.disposables.add(
                Single.fromCallable {
                    SponsorBlockClient.fetchSegments(
                        ctx,
                        streamUrl,
                        info.uploaderName,
                        info.uploaderUrl
                    )
                }
                    .subscribeOn(Schedulers.io())
                    .observeOn(AndroidSchedulers.mainThread())
                    .subscribe({ segs ->
                        rt.sbController.setSegments(segs)
                        applySeekBarSegments(playerUi, segs)
                        val curPos = (playerUi.player.exoPlayer?.currentPosition ?: 0L).toInt()
                        onUpdateProgress(playerUi, curPos)
                    }, { })
            )
        }

        val isLiveOrReplay = info.serviceId == 0 && (
            info.streamType == StreamType.LIVE_STREAM ||
                info.streamType == StreamType.POST_LIVE_STREAM ||
                info.hasLiveChat()
            )
        rt.danmakuView?.bindStream(
            if (isLiveOrReplay) streamUrl else null,
            info.streamType != StreamType.LIVE_STREAM,
            info.liveChatContinuation
        )
    }

    @JvmStatic
    fun onUpdateProgress(playerUi: VideoPlayerUi, currentProgressMs: Int) {
        val rt = getOrCreate(playerUi)
        val posMs = currentProgressMs.toLong()
        rt.danmakuView?.setPaused(playerUi.player.currentState == Player.STATE_PAUSED)
        rt.danmakuView?.updatePlaybackPosition(posMs)

        when (val decision = rt.sbController.evaluate(posMs)) {
            is SkipDecision.AutoSkip -> {
                playerUi.player.seekTo(decision.targetMs)
                showUnskipPill(playerUi, rt, decision.segment)
            }

            is SkipDecision.ShowManualSkip -> showManualSkipPill(playerUi, rt, decision.segment)

            is SkipDecision.ShowHighlight -> showHighlightPill(playerUi, rt, decision.segment)

            SkipDecision.None -> {
                if (!rt.sbController.canUnskip()) {
                    hideSbPill(rt)
                }
            }
        }
    }

    @JvmStatic
    fun onDestroy(playerUi: VideoPlayerUi) {
        val rt = synchronized(controllers) { controllers.remove(playerUi) } ?: return
        cancelSbPillAutoHide(rt)
        rt.disposables.clear()
        rt.danmakuView?.stop()
    }

    private fun cancelSbPillAutoHide(rt: PlayerRuntime) {
        rt.sbPillAutoHideRunnable?.let { mainHandler.removeCallbacks(it) }
        rt.sbPillAutoHideRunnable = null
    }

    private fun hideSbPill(rt: PlayerRuntime) {
        cancelSbPillAutoHide(rt)
        rt.sbPill?.tag = null
        rt.sbPill?.visibility = View.GONE
    }

    private fun showUnskipPill(
        playerUi: VideoPlayerUi,
        rt: PlayerRuntime,
        seg: SponsorBlockSegment
    ) {
        val ctx = playerUi.player.context
        val pill = rt.sbPill ?: return
        val tagKey = "unskip_${seg.uuid}"
        cancelSbPillAutoHide(rt)
        pill.tag = tagKey
        pill.text = "${ctx.getString(R.string.euphrates_sb_unskip)} (${seg.category.displayName})"
        pill.visibility = View.VISIBLE
        pill.setOnClickListener {
            val start = rt.sbController.markUnskipped()
            if (start != null) playerUi.player.seekTo(start)
            hideSbPill(rt)
        }
        val autoHide = Runnable {
            if (pill.tag == tagKey) {
                hideSbPill(rt)
            }
        }
        rt.sbPillAutoHideRunnable = autoHide
        mainHandler.postDelayed(autoHide, SponsorBlockController.UNSKIP_DISPLAY_MS)
    }

    private fun showManualSkipPill(
        playerUi: VideoPlayerUi,
        rt: PlayerRuntime,
        seg: SponsorBlockSegment
    ) {
        val ctx = playerUi.player.context
        val pill = rt.sbPill ?: return
        val tagKey = "manual_${seg.uuid}"
        if (pill.visibility == View.VISIBLE && pill.tag == tagKey) return
        cancelSbPillAutoHide(rt)
        pill.tag = tagKey
        pill.text = ctx.getString(R.string.euphrates_sb_skip_now, seg.category.displayName)
        pill.visibility = View.VISIBLE
        pill.setOnClickListener {
            hideSbPill(rt)
            playerUi.player.seekTo(seg.endMs)
        }
    }

    private fun showHighlightPill(
        playerUi: VideoPlayerUi,
        rt: PlayerRuntime,
        seg: SponsorBlockSegment
    ) {
        val ctx = playerUi.player.context
        val pill = rt.sbPill ?: return
        val tagKey = "hl_${seg.uuid}"
        if (pill.visibility == View.VISIBLE && pill.tag == tagKey) return
        cancelSbPillAutoHide(rt)
        pill.tag = tagKey
        pill.text = ctx.getString(R.string.euphrates_sb_jump_highlight)
        pill.visibility = View.VISIBLE
        pill.setOnClickListener {
            rt.sbController.dismissHighlight(seg.uuid)
            hideSbPill(rt)
            playerUi.player.seekTo(seg.startMs)
        }
        val autoHide = Runnable {
            rt.sbController.dismissHighlight(seg.uuid)
            if (pill.tag == tagKey) {
                hideSbPill(rt)
            }
        }
        rt.sbPillAutoHideRunnable = autoHide
        mainHandler.postDelayed(autoHide, SponsorBlockController.HIGHLIGHT_DISPLAY_MS)
    }

    private fun applySeekBarSegments(
        playerUi: VideoPlayerUi,
        segments: List<SponsorBlockSegment>
    ) {
        val sb = playerUi.binding.playbackSeekBar
        if (sb is ChaptersSeekBar) {
            sb.setSponsorBlockSegments(segments)
        }
    }

    @JvmStatic
    fun populateDetailDislikesAndActions(
        fragment: Fragment,
        info: StreamInfo,
        thumbsDownText: TextView,
        thumbsDownImg: View,
        thumbsDisabled: View,
        titleView: TextView,
        disposables: CompositeDisposable
    ) {
        val ctx = fragment.context ?: return
        if ((EuphratesPrefs.isOriginalTitlesEnabled(ctx) || EuphratesPrefs.isDeArrowEnabled(ctx)) &&
            info.name != null
        ) {
            titleView.text = info.name
        }
        if (info.serviceId == 0 && EuphratesPrefs.isRydEnabled(ctx) && info.dislikeCount < 0) {
            disposables.add(
                Single.fromCallable {
                    val votes = RydClient.fetchForUrl(ctx, info.url)
                    if (votes != null) {
                        RydClient.formatDislikes(votes, EuphratesPrefs.isRydPercentageEnabled(ctx))
                    } else {
                        ""
                    }
                }
                    .subscribeOn(Schedulers.io())
                    .observeOn(AndroidSchedulers.mainThread())
                    .subscribe({ formatted ->
                        if (formatted.isNotEmpty() && fragment.isAdded) {
                            thumbsDownText.text = formatted
                            thumbsDownText.visibility = View.VISIBLE
                            thumbsDownImg.visibility = View.VISIBLE
                            thumbsDisabled.visibility = View.GONE
                        }
                    }, { })
            )
        }
    }

    @JvmStatic
    fun addDetailMenuOptions(menu: Menu) {
        menu.add(Menu.NONE, MENU_ID_MUSIC_MODE, Menu.NONE, R.string.euphrates_music_mode)
            .setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
        menu.add(Menu.NONE, MENU_ID_SLEEP_TIMER, Menu.NONE, R.string.euphrates_sleep_timer)
            .setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
    }

    @JvmStatic
    fun handleDetailMenuClick(
        item: MenuItem,
        context: Context?,
        info: StreamInfo?,
        player: Player?
    ): Boolean {
        if (context == null) return false
        return when (item.itemId) {
            MENU_ID_MUSIC_MODE -> {
                if (info != null) {
                    MusicPlayerModeHelper.openInMusicMode(context, info)
                }
                true
            }

            MENU_ID_SLEEP_TIMER -> {
                if (player != null) {
                    SleepTimerDialog.show(context, player)
                }
                true
            }

            else -> false
        }
    }

    private fun createPill(context: Context, density: Float, bgColor: Int): TextView {
        val hPad = (14 * density).toInt()
        val vPad = (8 * density).toInt()
        return TextView(context).apply {
            setTextColor(Color.WHITE)
            textSize = 13f
            setPadding(hPad, vPad, hPad, vPad)
            background = GradientDrawable().apply {
                setColor(bgColor)
                cornerRadius = 18 * density
                setStroke((1 * density).toInt(), Color.argb(120, 255, 255, 255))
            }
        }
    }

    private fun createCompactAction(
        context: Context,
        density: Float,
        label: String,
        onClick: () -> Unit
    ): TextView = createPill(context, density, Color.argb(170, 20, 20, 20)).apply {
        text = label
        textSize = 12f
        val lp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        lp.marginEnd = (6 * density).toInt()
        layoutParams = lp
        setOnClickListener { onClick() }
    }
}
