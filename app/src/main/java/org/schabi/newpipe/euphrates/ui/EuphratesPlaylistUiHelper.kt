package org.schabi.newpipe.euphrates.ui

import android.content.Context
import android.view.Menu
import android.view.MenuItem
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.SearchView
import io.reactivex.rxjava3.disposables.CompositeDisposable
import java.util.function.Consumer
import org.schabi.newpipe.R
import org.schabi.newpipe.database.LocalItem
import org.schabi.newpipe.database.playlist.PlaylistStreamEntry
import org.schabi.newpipe.database.stream.StreamStatisticsEntry
import org.schabi.newpipe.euphrates.download.PlaylistDownloadHelper
import org.schabi.newpipe.euphrates.playlist.HistoryDateFilter
import org.schabi.newpipe.euphrates.playlist.PlaylistSortOption
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.player.playqueue.PlayQueue
import org.schabi.newpipe.player.playqueue.SinglePlayQueue
import org.schabi.newpipe.util.NavigationHelper

object EuphratesPlaylistUiHelper {
    private const val MENU_SEARCH = 0x7F01
    private const val MENU_SORT = 0x7F02
    private const val MENU_SHUFFLE_PLAY = 0x7F03
    private const val MENU_DOWNLOAD_ALL = 0x7F04
    private const val MENU_DATE_FILTER = 0x7F05

    class LocalPlaylistState {
        var rawItems: List<PlaylistStreamEntry> = emptyList()
        var query: String = ""
        var sort: PlaylistSortOption = PlaylistSortOption.DEFAULT
    }

    class HistoryState {
        var rawItems: List<StreamStatisticsEntry> = emptyList()
        var query: String = ""
        var sort: PlaylistSortOption = PlaylistSortOption.DEFAULT
        var dateFilter: HistoryDateFilter = HistoryDateFilter.ALL
    }

    @JvmStatic
    fun addPlaylistMenuItems(
        context: Context,
        menu: Menu,
        includeDateFilter: Boolean,
        includeShuffleAndDownload: Boolean,
        onQueryChanged: Consumer<String>
    ) {
        val searchItem = menu.add(Menu.NONE, MENU_SEARCH, Menu.NONE, R.string.euphrates_playlist_search)
        searchItem.setShowAsAction(MenuItem.SHOW_AS_ACTION_COLLAPSE_ACTION_VIEW or MenuItem.SHOW_AS_ACTION_IF_ROOM)
        val searchView = SearchView(context).apply {
            queryHint = context.getString(R.string.euphrates_playlist_search)
            setOnQueryTextListener(object : SearchView.OnQueryTextListener {
                override fun onQueryTextSubmit(query: String?): Boolean {
                    onQueryChanged.accept(query.orEmpty())
                    return true
                }

                override fun onQueryTextChange(newText: String?): Boolean {
                    onQueryChanged.accept(newText.orEmpty())
                    return true
                }
            })
        }
        searchItem.actionView = searchView

        menu.add(Menu.NONE, MENU_SORT, Menu.NONE, R.string.euphrates_playlist_sort)
            .setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
        if (includeDateFilter) {
            menu.add(Menu.NONE, MENU_DATE_FILTER, Menu.NONE, R.string.euphrates_history_date_filter)
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
        }
        if (includeShuffleAndDownload) {
            menu.add(Menu.NONE, MENU_SHUFFLE_PLAY, Menu.NONE, R.string.euphrates_playlist_shuffle_play)
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
            menu.add(Menu.NONE, MENU_DOWNLOAD_ALL, Menu.NONE, R.string.euphrates_playlist_download_all)
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
        }
    }

    @JvmStatic
    fun addRemotePlaylistMenuItems(menu: Menu) {
        menu.add(Menu.NONE, MENU_SHUFFLE_PLAY, Menu.NONE, R.string.euphrates_playlist_shuffle_play)
            .setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
        menu.add(Menu.NONE, MENU_DOWNLOAD_ALL, Menu.NONE, R.string.euphrates_playlist_download_all)
            .setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
    }

    @JvmStatic
    fun handleLocalPlaylistMenu(
        item: MenuItem,
        context: Context,
        state: LocalPlaylistState,
        visibleLocalItems: List<LocalItem>,
        disposables: CompositeDisposable,
        onReapply: Runnable
    ): Boolean {
        return when (item.itemId) {
            MENU_SORT -> {
                showSortDialog(context, state.sort) { chosen ->
                    state.sort = chosen
                    onReapply.run()
                }
                true
            }

            MENU_SHUFFLE_PLAY -> {
                val streams = visibleLocalItems.filterIsInstance<PlaylistStreamEntry>()
                    .map { it.toStreamInfoItem() }
                shuffleAndPlay(context, streams)
                true
            }

            MENU_DOWNLOAD_ALL -> {
                val streams = visibleLocalItems.filterIsInstance<PlaylistStreamEntry>()
                    .map { it.toStreamInfoItem() }
                PlaylistDownloadHelper.showDownloadPlaylistDialog(context, streams, disposables)
                true
            }

            else -> false
        }
    }

    @JvmStatic
    fun handleHistoryMenu(
        item: MenuItem,
        context: Context,
        state: HistoryState,
        onReapply: Runnable
    ): Boolean {
        return when (item.itemId) {
            MENU_SORT -> {
                showSortDialog(context, state.sort) { chosen ->
                    state.sort = chosen
                    onReapply.run()
                }
                true
            }

            MENU_DATE_FILTER -> {
                val opts = HistoryDateFilter.entries
                val labels = opts.map { it.label }.toTypedArray()
                AlertDialog.Builder(context)
                    .setTitle(R.string.euphrates_history_date_filter)
                    .setSingleChoiceItems(labels, opts.indexOf(state.dateFilter)) { dlg, which ->
                        state.dateFilter = opts[which]
                        dlg.dismiss()
                        onReapply.run()
                    }
                    .show()
                true
            }

            else -> false
        }
    }

    @JvmStatic
    fun handleRemotePlaylistMenu(
        item: MenuItem,
        context: Context,
        infoItems: List<InfoItem>,
        disposables: CompositeDisposable
    ): Boolean {
        val streams = infoItems.filterIsInstance<StreamInfoItem>()
        return when (item.itemId) {
            MENU_SHUFFLE_PLAY -> {
                shuffleAndPlay(context, streams)
                true
            }

            MENU_DOWNLOAD_ALL -> {
                PlaylistDownloadHelper.showDownloadPlaylistDialog(context, streams, disposables)
                true
            }

            else -> false
        }
    }

    private fun showSortDialog(
        context: Context,
        current: PlaylistSortOption,
        onSelect: (PlaylistSortOption) -> Unit
    ) {
        val opts = PlaylistSortOption.entries
        val labels = opts.map { it.label }.toTypedArray()
        AlertDialog.Builder(context)
            .setTitle(R.string.euphrates_playlist_sort)
            .setSingleChoiceItems(labels, opts.indexOf(current)) { dlg, which ->
                onSelect(opts[which])
                dlg.dismiss()
            }
            .show()
    }

    private fun shuffleAndPlay(context: Context, streams: List<StreamInfoItem>) {
        if (streams.isEmpty()) return
        val shuffled = streams.shuffled()
        val queue: PlayQueue = SinglePlayQueue(shuffled, 0)
        NavigationHelper.playOnMainPlayer(context, queue, false)
    }
}
