package org.schabi.newpipe.euphrates.settings

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.EditText
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.preference.Preference
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.schedulers.Schedulers
import org.schabi.newpipe.DownloaderImpl
import org.schabi.newpipe.R
import org.schabi.newpipe.euphrates.auth.YouTubeLoginActivity
import org.schabi.newpipe.euphrates.backup.ScheduledBackupWorker
import org.schabi.newpipe.euphrates.ytdlp.YtDlpEngine
import org.schabi.newpipe.settings.BasePreferenceFragment

abstract class BaseEuphratesPreferenceFragment : BasePreferenceFragment() {
    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        preferenceManager.sharedPreferencesName = EuphratesPrefs.PREFS_NAME
        preferenceManager.sharedPreferencesMode = Context.MODE_PRIVATE
        addPreferencesFromResourceRegistry()
    }
}

class EuphratesSettingsFragment : BaseEuphratesPreferenceFragment()

class EuphratesSponsorBlockSettingsFragment : BaseEuphratesPreferenceFragment()

class EuphratesFilterSettingsFragment : BaseEuphratesPreferenceFragment()

class EuphratesPlaybackSettingsFragment : BaseEuphratesPreferenceFragment()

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
        refreshVersionSummary(updatePref)
        updatePref.setOnPreferenceClickListener {
            updatePref.setSummary(R.string.euphrates_ytdlp_updating)
            updatePref.isEnabled = false
            disposables.add(
                Single.fromCallable {
                    val nightly = EuphratesPrefs.isYtDlpNightly(requireContext())
                    YtDlpEngine.update(requireContext(), nightly)
                }
                    .subscribeOn(Schedulers.io())
                    .observeOn(AndroidSchedulers.mainThread())
                    .subscribe({ msg ->
                        updatePref.isEnabled = true
                        updatePref.summary = msg
                        Toast.makeText(requireContext(), msg, Toast.LENGTH_SHORT).show()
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
            Single.fromCallable { YtDlpEngine.getVersion(requireContext()) ?: "Not initialized" }
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe({ ver -> pref.summary = "Installed: $ver" }, { })
        )
    }

    override fun onDestroy() {
        disposables.dispose()
        super.onDestroy()
    }
}

class EuphratesNetworkSettingsFragment : BaseEuphratesPreferenceFragment() {
    override fun onResume() {
        super.onResume()
        preferenceManager.sharedPreferences?.registerOnSharedPreferenceChangeListener(listener)
    }

    override fun onPause() {
        preferenceManager.sharedPreferences?.unregisterOnSharedPreferenceChangeListener(listener)
        super.onPause()
    }

    private val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        DownloaderImpl.reinitWithNetworkSettings(requireContext().applicationContext)
    }
}

class EuphratesBackupSettingsFragment : BaseEuphratesPreferenceFragment() {
    private val disposables = CompositeDisposable()

    private val folderLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching {
                requireContext().contentResolver.takePersistableUriPermission(uri, flags)
            }
            EuphratesPrefs.setBackupFolderUri(requireContext(), uri.toString())
            updateFolderSummary()
            ScheduledBackupWorker.syncSchedule(requireContext())
        }
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        super.onCreatePreferences(savedInstanceState, rootKey)
        updateFolderSummary()
        findPreference<Preference>("euphrates_pref_backup_folder")?.setOnPreferenceClickListener {
            folderLauncher.launch(null)
            true
        }
        findPreference<Preference>("euphrates_pref_backup_now")?.setOnPreferenceClickListener {
            disposables.add(
                Single.fromCallable { ScheduledBackupWorker.runBackupNow(requireContext()) }
                    .subscribeOn(Schedulers.io())
                    .observeOn(AndroidSchedulers.mainThread())
                    .subscribe({ result ->
                        result.onSuccess { name ->
                            Toast.makeText(
                                requireContext(),
                                getString(R.string.euphrates_backup_done, name),
                                Toast.LENGTH_LONG
                            ).show()
                        }.onFailure { err ->
                            Toast.makeText(
                                requireContext(),
                                getString(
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
        findPreference<Preference>(EuphratesPrefs.KEY_BACKUP_ENABLED)
            ?.setOnPreferenceChangeListener { _, _ ->
                view?.post { ScheduledBackupWorker.syncSchedule(requireContext()) }
                true
            }
    }

    private fun updateFolderSummary() {
        val uri = EuphratesPrefs.getBackupFolderUri(requireContext())
        val pref = findPreference<Preference>("euphrates_pref_backup_folder") ?: return
        if (uri.isBlank()) {
            pref.setSummary(R.string.euphrates_backup_folder_unset)
        } else {
            pref.summary = uri
        }
    }

    override fun onDestroy() {
        disposables.dispose()
        super.onDestroy()
    }
}
