/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.BuildConfig
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.update.GithubAppUpdater
import org.fcitx.fcitx5.android.ui.common.PaddingPreferenceFragment
import org.fcitx.fcitx5.android.ui.common.withLoadingDialog
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute
import org.fcitx.fcitx5.android.utils.Const
import org.fcitx.fcitx5.android.utils.addCategory
import org.fcitx.fcitx5.android.utils.addPreference
import org.fcitx.fcitx5.android.utils.formatDateTime
import org.fcitx.fcitx5.android.utils.navigateWithAnim
import org.fcitx.fcitx5.android.utils.toast

class AboutFragment : PaddingPreferenceFragment() {

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        preferenceScreen = preferenceManager.createPreferenceScreen(requireContext()).apply {
            addPreference(R.string.jianyue_usage_notice, R.string.jianyue_usage_notice_summary) {
                AlertDialog.Builder(requireContext())
                    .setTitle(R.string.jianyue_usage_notice)
                    .setMessage(R.string.jianyue_usage_notice_body)
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
            }
            addPreference(R.string.privacy_policy) {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Const.privacyPolicyUrl)))
            }
            addPreference(
                R.string.open_source_licenses,
                R.string.licenses_of_third_party_libraries
            ) {
                navigateWithAnim(SettingsRoute.License)
            }
            addPreference(R.string.source_code, R.string.github_repo) {
                startActivity(Intent(ACTION_VIEW_REPO))
            }
            addPreference(R.string.license, Const.licenseSpdxId) {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Const.licenseUrl)))
            }
            addCategory(R.string.version) {
                isIconSpaceReserved = false
                addPreference(R.string.current_version, Const.versionName)
                addPreference(R.string.jianyue_check_update, R.string.jianyue_check_update_summary) {
                    checkForUpdate()
                }
                addPreference(R.string.build_git_hash, BuildConfig.BUILD_GIT_HASH) {
                    val commit = BuildConfig.BUILD_GIT_HASH.substringBefore('-')
                    val uri = Uri.parse("${Const.githubRepo}/commit/${commit}")
                    startActivity(Intent(Intent.ACTION_VIEW, uri))
                }
                addPreference(R.string.build_time, formatDateTime(BuildConfig.BUILD_TIME))
            }
        }
    }

    private val ACTION_VIEW_REPO: Intent
        get() = Intent(Intent.ACTION_VIEW, Uri.parse(Const.githubRepo))

    private fun checkForUpdate() {
        val ctx = requireContext()
        lifecycleScope.withLoadingDialog(ctx, R.string.jianyue_checking_update) {
            val result = withContext(Dispatchers.IO) { GithubAppUpdater.checkLatest() }
            when (result) {
                is GithubAppUpdater.CheckResult.UpToDate -> {
                    AlertDialog.Builder(ctx)
                        .setTitle(R.string.jianyue_check_update)
                        .setMessage(getString(R.string.jianyue_update_up_to_date, result.current))
                        .setPositiveButton(android.R.string.ok, null)
                        .show()
                }
                is GithubAppUpdater.CheckResult.UpdateAvailable -> {
                    showUpdateDialog(result.release)
                }
                is GithubAppUpdater.CheckResult.NoApkAsset -> {
                    AlertDialog.Builder(ctx)
                        .setTitle(R.string.jianyue_check_update)
                        .setMessage(
                            getString(R.string.jianyue_update_no_apk, result.release.version)
                        )
                        .setPositiveButton(R.string.jianyue_open_release_page) { _, _ ->
                            GithubAppUpdater.openReleasesPage(ctx, result.release.htmlUrl)
                        }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                }
                is GithubAppUpdater.CheckResult.Error -> {
                    AlertDialog.Builder(ctx)
                        .setTitle(R.string.jianyue_check_update)
                        .setMessage(getString(R.string.jianyue_update_error, result.message))
                        .setPositiveButton(R.string.jianyue_open_release_page) { _, _ ->
                            GithubAppUpdater.openReleasesPage(ctx)
                        }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                }
            }
        }
    }

    private fun showUpdateDialog(release: GithubAppUpdater.ReleaseInfo) {
        val ctx = requireContext()
        val notes = release.body.trim().ifBlank { getString(R.string.jianyue_update_no_notes) }
        val msg = buildString {
            append(
                getString(
                    R.string.jianyue_update_available,
                    GithubAppUpdater.currentVersionName(),
                    release.version,
                )
            )
            append("\n\n")
            append(notes.take(1200))
        }
        AlertDialog.Builder(ctx)
            .setTitle(release.name.ifBlank { release.tag })
            .setMessage(msg)
            .setPositiveButton(R.string.jianyue_download_install) { _, _ ->
                downloadAndInstall(release)
            }
            .setNeutralButton(R.string.jianyue_open_release_page) { _, _ ->
                GithubAppUpdater.openReleasesPage(ctx, release.htmlUrl)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun downloadAndInstall(release: GithubAppUpdater.ReleaseInfo) {
        val ctx = requireContext()
        lifecycleScope.launch {
            try {
                ctx.toast(R.string.jianyue_downloading_update)
                val apk = withContext(Dispatchers.IO) {
                    GithubAppUpdater.downloadApk(ctx, release)
                }
                val started = GithubAppUpdater.installApk(ctx, apk)
                if (!started) {
                    ctx.toast(R.string.jianyue_allow_unknown_sources)
                }
            } catch (e: Exception) {
                AlertDialog.Builder(ctx)
                    .setTitle(R.string.jianyue_check_update)
                    .setMessage(
                        getString(
                            R.string.jianyue_update_error,
                            e.message ?: "download failed",
                        )
                    )
                    .setPositiveButton(R.string.jianyue_open_release_page) { _, _ ->
                        GithubAppUpdater.openReleasesPage(ctx, release.htmlUrl)
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        }
    }
}
