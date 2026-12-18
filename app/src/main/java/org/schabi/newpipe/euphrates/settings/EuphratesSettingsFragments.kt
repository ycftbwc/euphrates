package org.schabi.newpipe.euphrates.settings

import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.widget.EditText
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.schedulers.Schedulers
import org.schabi.newpipe.DownloaderImpl
import org.schabi.newpipe.R
import org.schabi.newpipe.euphrates.auth.YouTubeLoginActivity
import org.schabi.newpipe.euphrates.backup.ScheduledBackupWorker
import org.schabi.newpipe.euphrates.ytdlp.YtDlpEngine
import org.schabi.newpipe.euphrates.ytdlp.YtDlpPhase
import org.schabi.newpipe.settings.BasePreferenceFragment

abstract class BaseEuphratesPreferenceFragment : BasePreferenceFragment() {
    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        EuphratesPrefs.prefs(requireContext())
        addPreferencesFromResourceRegistry()
    }
}

class EuphratesSponsorBlockSettingsFragment : BaseEuphratesPreferenceFragment()

class EuphratesFilterSettingsFragment : BaseEuphratesPreferenceFragment()

class EuphratesPlaybackSettingsFragment : BaseEuphratesPreferenceFragment()

class EuphratesDanmakuSettingsFragment : BaseEuphratesPreferenceFragment()

class EuphratesYouTubeSettingsFragment : BaseEuphratesPreferenceFragment() {
    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        super.onCreatePreferences(savedInstanceState, rootKey)
        findPreference<Preference>("euphrates_pref_yt_login")?.setOnPreferenceClickListener {
            startActivity(Intent(requireContext(), YouTubeLoginActivity::class.java))
            true
        }
        findPreference<Preference>("euphrates_pref_yt_import_cookies")?.setOnPreferenceClickListener {
            showImportCookiesDialog()
            true
        }
        findPreference<Preference>("euphrates_pref_yt_clear_cookies")?.setOnPreferenceClickListener {
            EuphratesPrefs.setYouTubeCookies(requireContext(), "")
            Toast.makeText(
                requireContext(),
                R.string.euphrates_yt_cookies_cleared,
                Toast.LENGTH_SHORT
            ).show()
            true
        }
    }

    private fun showImportCookiesDialog() {
        val input = EditText(requireContext()).apply {
            hint = "SAPISID=...; __Secure-3PAPISID=..."
            setText(EuphratesPrefs.getYouTubeCookies(requireContext()))
        }
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.euphrates_yt_import_cookies_title)
            .setView(input)
            .setPositiveButton(R.string.ok) { _, _ ->
                EuphratesPrefs.setYouTubeCookies(
                    requireContext(),
                    input.text?.toString().orEmpty()
                )
                Toast.makeText(
                    requireContext(),
                    R.string.euphrates_yt_login_saved,
                    Toast.LENGTH_SHORT
                ).show()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }
}

class EuphratesExtractorSettingsFragment : BaseEuphratesPreferenceFragment() {
    private val disposables = CompositeDisposable()

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        super.onCreatePreferences(savedInstanceState, rootKey)
        val updatePref = findPreference<Preference>("euphrates_pref_ytdlp_update") ?: return
        if (YtDlpEngine.currentProgress().phase == YtDlpPhase.IDLE) {
            YtDlpEngine.initAsync(requireContext())
        }
        refreshVersionSummary(updatePref)
        disposables.add(
            YtDlpEngine.observeProgress()
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe({ p ->
                    val busy = p.phase == YtDlpPhase.UNPACKING_PYTHON ||
                        p.phase == YtDlpPhase.UNPACKING_YTDLP ||
                        p.phase == YtDlpPhase.UNPACKING_FFMPEG ||
                        p.phase == YtDlpPhase.UNPACKING_ARIA2C ||
                        p.phase == YtDlpPhase.CHECKING_UPDATE ||
                        p.phase == YtDlpPhase.DOWNLOADING_UPDATE
                    updatePref.isEnabled = !busy
                    if (busy || p.phase == YtDlpPhase.ERROR) {
                        updatePref.summary = p.detail
                    } else {
                        refreshVersionSummary(updatePref)
                    }
                }, { })
        )
        updatePref.setOnPreferenceClickListener {
            updatePref.setSummary(R.string.euphrates_ytdlp_updating)
            updatePref.isEnabled = false
            disposables.add(
                Single.fromCallable {
                    val channel = EuphratesPrefs.getYtDlpChannel(requireContext())
                    YtDlpEngine.update(requireContext(), channel)
                }
                    .subscribeOn(Schedulers.io())
                    .observeOn(AndroidSchedulers.mainThread())
                    .subscribe({ msg ->
                        updatePref.isEnabled = true
                        Toast.makeText(requireContext(), msg, Toast.LENGTH_SHORT).show()
                        refreshVersionSummary(updatePref)
                    }, { err ->
                        updatePref.isEnabled = true
                        updatePref.summary = err.localizedMessage ?: "Update failed"
                    })
            )
            true
        }
    }

    private fun refreshVersionSummary(pref: Preference) {
        disposables.add(
            Single.fromCallable { YtDlpEngine.getRuntimeSummary(requireContext()) }
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe({ summary -> pref.summary = summary }, { })
        )
    }

    override fun onDestroy() {
        disposables.dispose()
        super.onDestroy()
    }
}

class EuphratesNetworkSettingsFragment : BaseEuphratesPreferenceFragment() {
    private val networkKeys = setOf(
        EuphratesPrefs.KEY_CONSCRYPT_ENABLED,
        EuphratesPrefs.KEY_DOH_PROVIDER,
        EuphratesPrefs.KEY_DOH_CUSTOM_URL,
        EuphratesPrefs.KEY_PROXY_TYPE,
        EuphratesPrefs.KEY_PROXY_HOST,
        EuphratesPrefs.KEY_PROXY_PORT,
        EuphratesPrefs.KEY_CENSOR_BYPASS
    )

    override fun onResume() {
        super.onResume()
        preferenceManager.sharedPreferences?.registerOnSharedPreferenceChangeListener(listener)
    }

    override fun onPause() {
        preferenceManager.sharedPreferences?.unregisterOnSharedPreferenceChangeListener(listener)
        super.onPause()
    }

    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key in networkKeys) {
            DownloaderImpl.reinitWithNetworkSettings(requireContext().applicationContext)
        }
    }
}

object EuphratesBackupPrefsBinder {
    @JvmStatic
    fun bind(fragment: PreferenceFragmentCompat) {
        val ctx = fragment.requireContext()
        EuphratesPrefs.prefs(ctx)
        val disposables = CompositeDisposable()
        fragment.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                disposables.dispose()
            }
        })

        val updateFolderSummary = {
            val pref = fragment.findPreference<Preference>("euphrates_pref_backup_folder")
            if (pref != null) {
                val uri = EuphratesPrefs.getBackupFolderUri(fragment.requireContext())
                if (uri.isBlank()) {
                    pref.setSummary(R.string.euphrates_backup_folder_unset)
                } else {
                    pref.summary = uri
                }
            }
        }

        val folderLauncher = fragment.registerForActivityResult(
            ActivityResultContracts.OpenDocumentTree()
        ) { uri ->
            if (uri != null) {
                val c = fragment.requireContext()
                val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                runCatching {
                    c.contentResolver.takePersistableUriPermission(uri, flags)
                }
                EuphratesPrefs.setBackupFolderUri(c, uri.toString())
                updateFolderSummary()
                ScheduledBackupWorker.syncSchedule(c)
            }
        }

        updateFolderSummary()
        fragment.findPreference<Preference>("euphrates_pref_backup_folder")
            ?.setOnPreferenceClickListener {
                folderLauncher.launch(null)
                true
            }
        fragment.findPreference<Preference>("euphrates_pref_backup_now")
            ?.setOnPreferenceClickListener {
                disposables.add(
                    Single.fromCallable {
                        ScheduledBackupWorker.runBackupNow(fragment.requireContext())
                    }
                        .subscribeOn(Schedulers.io())
                        .observeOn(AndroidSchedulers.mainThread())
                        .subscribe({ result ->
                            val c = fragment.context ?: return@subscribe
                            result.onSuccess { name ->
                                Toast.makeText(
                                    c,
                                    c.getString(R.string.euphrates_backup_done, name),
                                    Toast.LENGTH_LONG
                                ).show()
                            }.onFailure { err ->
                                Toast.makeText(
                                    c,
                                    c.getString(
                                        R.string.euphrates_backup_failed,
                                        err.localizedMessage ?: "error"
                                    ),
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }, { })
                )
                true
            }
        val syncScheduleListener = Preference.OnPreferenceChangeListener { _, _ ->
            fragment.view?.post { ScheduledBackupWorker.syncSchedule(fragment.requireContext()) }
            true
        }
        fragment.findPreference<Preference>(EuphratesPrefs.KEY_BACKUP_ENABLED)
            ?.onPreferenceChangeListener = syncScheduleListener
        fragment.findPreference<Preference>(EuphratesPrefs.KEY_BACKUP_INTERVAL_DAYS)
            ?.onPreferenceChangeListener = syncScheduleListener
        fragment.findPreference<Preference>(EuphratesPrefs.KEY_BACKUP_RETENTION)
            ?.onPreferenceChangeListener = syncScheduleListener
    }
}
