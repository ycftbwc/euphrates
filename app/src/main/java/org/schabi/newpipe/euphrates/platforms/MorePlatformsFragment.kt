package org.schabi.newpipe.euphrates.platforms

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.schedulers.Schedulers
import org.schabi.newpipe.R
import org.schabi.newpipe.util.NavigationHelper

class MorePlatformsFragment : Fragment() {
    private val disposables = CompositeDisposable()
    private lateinit var recycler: RecyclerView
    private lateinit var progress: ProgressBar
    private lateinit var emptyView: TextView
    private lateinit var queryInput: EditText
    private lateinit var platformGroup: RadioGroup
    private lateinit var bitChuteRadio: RadioButton
    private val adapter = PlatformAdapter { item ->
        NavigationHelper.openVideoDetailFragment(
            requireContext(),
            parentFragmentManager,
            0,
            item.url,
            item.title,
            null,
            false
        )
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.euphrates_fragment_platforms, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        requireActivity().setTitle(R.string.euphrates_more_platforms)

        platformGroup = view.findViewById(R.id.euphrates_platform_group)
        bitChuteRadio = view.findViewById(R.id.euphrates_radio_bitchute)
        queryInput = view.findViewById(R.id.euphrates_platform_query)
        val goBtn = view.findViewById<Button>(R.id.euphrates_platform_go_btn)
        progress = view.findViewById(R.id.euphrates_platform_progress)
        emptyView = view.findViewById(R.id.euphrates_platform_empty)
        recycler = view.findViewById(R.id.euphrates_platform_recycler)

        recycler.layoutManager = LinearLayoutManager(requireContext())
        recycler.adapter = adapter

        goBtn.setOnClickListener { runSearchOrOpen() }
        queryInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                runSearchOrOpen()
                true
            } else {
                false
            }
        }
    }

    private fun runSearchOrOpen() {
        val text = queryInput.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return

        if (YtDlpUrlHelper.isValidHttpUrl(text)) {
            NavigationHelper.openVideoDetailFragment(
                requireContext(),
                parentFragmentManager,
                0,
                text,
                text,
                null,
                false
            )
            return
        }

        val platform = if (bitChuteRadio.isChecked) {
            ExternalPlatform.BITCHUTE
        } else {
            ExternalPlatform.RUMBLE
        }
        progress.visibility = View.VISIBLE
        emptyView.visibility = View.GONE
        disposables.add(
            Single.fromCallable { BitChuteRumbleClient.search(platform, text) }
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe({ items ->
                    progress.visibility = View.GONE
                    adapter.submit(items)
                    emptyView.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
                }, {
                    progress.visibility = View.GONE
                    emptyView.visibility = View.VISIBLE
                })
        )
    }

    override fun onDestroyView() {
        disposables.clear()
        super.onDestroyView()
    }

    private class PlatformAdapter(
        private val onClick: (PlatformSearchItem) -> Unit
    ) : RecyclerView.Adapter<PlatformAdapter.Holder>() {
        private val items = ArrayList<PlatformSearchItem>()

        fun submit(newItems: List<PlatformSearchItem>) {
            items.clear()
            items.addAll(newItems)
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val density = parent.resources.displayMetrics.density
            val pad = (12 * density).toInt()
            val container = LinearLayout(parent.context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(pad, pad, pad, pad)
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            val title = TextView(parent.context).apply {
                textSize = 15f
                maxLines = 2
            }
            val sub = TextView(parent.context).apply {
                textSize = 12f
                alpha = 0.75f
            }
            container.addView(title)
            container.addView(sub)
            return Holder(container, title, sub)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val item = items[position]
            holder.title.text = item.title
            val meta = listOf(item.platform.label, item.uploader, item.durationText)
                .filter { it.isNotBlank() }
                .joinToString(" • ")
            holder.subtitle.text = meta
            holder.itemView.setOnClickListener { onClick(item) }
        }

        override fun getItemCount(): Int = items.size

        class Holder(
            root: View,
            val title: TextView,
            val subtitle: TextView
        ) : RecyclerView.ViewHolder(root)
    }
}
