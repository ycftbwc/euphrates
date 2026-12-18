/*
 * SPDX-FileCopyrightText: 2019-2026 NewPipe contributors <https://newpipe.net>
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.util

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonParser
import com.grack.nanojson.JsonWriter
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.services.peertube.PeertubeInstance

object PeertubeHelper {

    private const val KEY_DEFAULTS_SEEDED_V1 = "euphrates_peertube_defaults_seeded_v1"

    @JvmField
    val DEFAULT_INSTANCES: List<PeertubeInstance> = listOf(
        PeertubeInstance.DEFAULT_INSTANCE,
        PeertubeInstance("https://peertube.tv", "PeerTube.TV"),
        PeertubeInstance("https://tilvids.com", "TILvids"),
        PeertubeInstance("https://makertube.net", "MakerTube"),
        PeertubeInstance("https://diode.zone", "Diode Zone"),
        PeertubeInstance("https://spectra.video", "Spectra Video"),
        PeertubeInstance("https://video.blender.org", "Blender Video"),
        PeertubeInstance("https://peertube.linuxrocks.online", "LinuxRocks PeerTube"),
        PeertubeInstance("https://fediverse.tv", "FediverseTV"),
        PeertubeInstance("https://dalek.zone", "Dalek Zone"),
        PeertubeInstance("https://tube.kockatoo.org", "Kockatoo Tube"),
        PeertubeInstance("https://peertube.cpy.re", "PeerTube (cpy.re)"),
        PeertubeInstance("https://video.ploud.fr", "Ploud Video France"),
        PeertubeInstance("https://peertube.stream", "PeerTube Stream")
    )

    @JvmStatic
    val currentInstance: PeertubeInstance
        get() = ServiceList.PeerTube.instance

    @JvmStatic
    @JvmOverloads
    fun defaultInstanceList(current: PeertubeInstance = currentInstance): List<PeertubeInstance> {
        val currentNorm = normalizeUrl(current.url)
        val hasCurrent = DEFAULT_INSTANCES.any { normalizeUrl(it.url) == currentNorm }
        return if (hasCurrent || currentNorm.isEmpty()) {
            DEFAULT_INSTANCES
        } else {
            listOf(current) + DEFAULT_INSTANCES
        }
    }

    @JvmStatic
    fun getInstanceList(context: Context): List<PeertubeInstance> {
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(context)
        val savedInstanceListKey = context.getString(R.string.peertube_instance_list_key)
        val savedJson = sharedPreferences.getString(savedInstanceListKey, null)
            ?: return defaultInstanceList()

        val savedList = runCatching {
            JsonParser.`object`().from(savedJson).getArray("instances", null)
                ?.filterIsInstance<JsonObject>()
                ?.mapNotNull { obj ->
                    val url = obj.getString("url", "").trim()
                    val name = obj.getString("name", "").trim()
                    if (url.isEmpty()) null else PeertubeInstance(url, name.ifEmpty { url })
                }
        }.getOrNull() ?: return defaultInstanceList()

        if (!sharedPreferences.getBoolean(KEY_DEFAULTS_SEEDED_V1, false)) {
            val merged = mergeMissingDefaults(savedList)
            saveInstanceList(sharedPreferences, savedInstanceListKey, merged)
            sharedPreferences.edit { putBoolean(KEY_DEFAULTS_SEEDED_V1, true) }
            return merged
        }
        return if (savedList.isEmpty()) defaultInstanceList() else savedList
    }

    private fun mergeMissingDefaults(existing: List<PeertubeInstance>): List<PeertubeInstance> {
        val seen = existing.map { normalizeUrl(it.url) }.toHashSet()
        val merged = ArrayList(existing)
        for (def in DEFAULT_INSTANCES) {
            if (seen.add(normalizeUrl(def.url))) {
                merged.add(def)
            }
        }
        return merged
    }

    private fun saveInstanceList(
        sharedPreferences: SharedPreferences,
        key: String,
        instances: List<PeertubeInstance>
    ) {
        val jsonWriter = JsonWriter.string().`object`().array("instances")
        for (instance in instances) {
            jsonWriter.`object`()
            jsonWriter.value("name", instance.name)
            jsonWriter.value("url", instance.url)
            jsonWriter.end()
        }
        val jsonToSave = jsonWriter.end().end().done()
        sharedPreferences.edit { putString(key, jsonToSave) }
    }

    private fun normalizeUrl(url: String?): String {
        return url?.trim()?.trimEnd('/')?.lowercase().orEmpty()
    }

    @JvmStatic
    fun selectInstance(instance: PeertubeInstance, context: Context): PeertubeInstance {
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(context)
        val selectedInstanceKey = context.getString(R.string.peertube_selected_instance_key)

        val jsonWriter = JsonWriter.string().`object`()
        jsonWriter.value("name", instance.name)
        jsonWriter.value("url", instance.url)
        val jsonToSave = jsonWriter.end().done()

        sharedPreferences.edit { putString(selectedInstanceKey, jsonToSave) }
        ServiceList.PeerTube.instance = instance
        return instance
    }
}
