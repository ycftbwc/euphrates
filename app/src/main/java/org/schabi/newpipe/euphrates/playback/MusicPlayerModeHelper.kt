package org.schabi.newpipe.euphrates.playback

import android.content.Context
import org.schabi.newpipe.euphrates.settings.EuphratesPrefs
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.player.playqueue.SinglePlayQueue
import org.schabi.newpipe.util.NavigationHelper

object MusicPlayerModeHelper {
    @JvmStatic
    fun openInMusicMode(context: Context, info: StreamInfo) {
        NavigationHelper.playOnBackgroundPlayer(context, SinglePlayQueue(info), true)
    }

    @JvmStatic
    fun shouldAutoStartMusicMode(context: Context, info: StreamInfo): Boolean {
        if (!EuphratesPrefs.isMusicModeAutoEnabled(context)) return false
        return info.category?.equals("Music", ignoreCase = true) == true
    }
}
