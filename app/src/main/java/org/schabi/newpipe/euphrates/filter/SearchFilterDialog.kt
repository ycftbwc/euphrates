package org.schabi.newpipe.euphrates.filter

import android.content.Context
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import org.schabi.newpipe.R

object SearchFilterDialog {
    @JvmStatic
    fun show(context: Context, onApply: Runnable) {
        val current = SearchFilterProtobuf.activeConfig
        val pad = (16 * context.resources.displayMetrics.density).toInt()
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }

        val sortSpinner = addSpinner(
            context,
            container,
            "Sort by",
            SearchSortOrder.entries.map { it.label },
            SearchSortOrder.entries.indexOf(current.sort)
        )
        val dateSpinner = addSpinner(
            context,
            container,
            "Upload date",
            SearchUploadDate.entries.map { it.label },
            SearchUploadDate.entries.indexOf(current.uploadDate)
        )
        val typeSpinner = addSpinner(
            context,
            container,
            "Type",
            SearchResultType.entries.map { it.label },
            SearchResultType.entries.indexOf(current.type)
        )
        val durSpinner = addSpinner(
            context,
            container,
            "Duration",
            SearchDurationFilter.entries.map { it.label },
            SearchDurationFilter.entries.indexOf(current.duration)
        )

        val hdBox = CheckBox(context).apply {
            text = "HD"
            isChecked = current.hd
        }
        val fourKBox = CheckBox(context).apply {
            text = "4K"
            isChecked = current.fourK
        }
        val subBox = CheckBox(context).apply {
            text = "Subtitles/CC"
            isChecked = current.subtitles
        }
        val ccBox = CheckBox(context).apply {
            text = "Creative Commons"
            isChecked = current.creativeCommons
        }
        val liveBox = CheckBox(context).apply {
            text = "Live"
            isChecked = current.live
        }
        val hdrBox = CheckBox(context).apply {
            text = "HDR"
            isChecked = current.hdr
        }
        listOf(hdBox, fourKBox, subBox, ccBox, liveBox, hdrBox).forEach(container::addView)

        val presets = SearchFilterPresetStore.loadPresets(context)
        if (presets.isNotEmpty()) {
            val presetLabel = TextView(context).apply {
                setText(R.string.euphrates_filter_presets)
                setPadding(0, pad / 2, 0, 4)
            }
            container.addView(presetLabel)
            for (preset in presets) {
                val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
                val applyBtn = TextView(context).apply {
                    text = "• ${preset.name}"
                    textSize = 15f
                    setPadding(8, 12, 16, 12)
                    layoutParams = LinearLayout.LayoutParams(
                        0,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        1f
                    )
                    setOnClickListener {
                        SearchFilterProtobuf.setActiveConfig(preset.config)
                        onApply.run()
                    }
                }
                val delBtn = TextView(context).apply {
                    text = "✕"
                    textSize = 15f
                    setPadding(16, 12, 8, 12)
                    setOnClickListener {
                        SearchFilterPresetStore.deletePreset(context, preset.name)
                        row.visibility = android.view.View.GONE
                    }
                }
                row.addView(applyBtn)
                row.addView(delBtn)
                container.addView(row)
            }
        }

        val buildConfig = {
            SearchFilterConfig(
                sort = SearchSortOrder.entries[sortSpinner.selectedItemPosition],
                uploadDate = SearchUploadDate.entries[dateSpinner.selectedItemPosition],
                type = SearchResultType.entries[typeSpinner.selectedItemPosition],
                duration = SearchDurationFilter.entries[durSpinner.selectedItemPosition],
                hd = hdBox.isChecked,
                subtitles = subBox.isChecked,
                creativeCommons = ccBox.isChecked,
                live = liveBox.isChecked,
                fourK = fourKBox.isChecked,
                hdr = hdrBox.isChecked
            )
        }

        val scroll = ScrollView(context).apply { addView(container) }
        AlertDialog.Builder(context)
            .setTitle(R.string.euphrates_adv_filters)
            .setView(scroll)
            .setPositiveButton(R.string.ok) { _, _ ->
                SearchFilterProtobuf.setActiveConfig(buildConfig())
                onApply.run()
            }
            .setNeutralButton(R.string.euphrates_save_preset) { _, _ ->
                val cfg = buildConfig()
                val input = EditText(context).apply { hint = "Preset name" }
                AlertDialog.Builder(context)
                    .setTitle(R.string.euphrates_save_preset)
                    .setView(input)
                    .setPositiveButton(R.string.ok) { _, _ ->
                        SearchFilterPresetStore.savePreset(
                            context,
                            input.text?.toString().orEmpty(),
                            cfg
                        )
                        SearchFilterProtobuf.setActiveConfig(cfg)
                        onApply.run()
                    }
                    .setNegativeButton(R.string.cancel, null)
                    .show()
            }
            .setNegativeButton(R.string.euphrates_clear_filters) { _, _ ->
                SearchFilterProtobuf.clearActiveConfig()
                onApply.run()
            }
            .show()
    }

    private fun addSpinner(
        context: Context,
        parent: LinearLayout,
        label: String,
        items: List<String>,
        selectedIndex: Int
    ): Spinner {
        val tv = TextView(context).apply { text = label }
        val sp = Spinner(context).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, items)
            setSelection(selectedIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0)))
        }
        parent.addView(tv)
        parent.addView(sp)
        return sp
    }
}
