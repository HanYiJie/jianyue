/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.utils

import org.fcitx.fcitx5.android.BuildConfig

object Const {
    const val versionName = "${BuildConfig.VERSION_NAME}-${BuildConfig.BUILD_TYPE}"
    /** JianYue product repo (About / update check). Upstream fcitx5 is credited separately. */
    const val githubRepo = "https://github.com/HanYiJie/jianyue"
    const val githubOwner = "HanYiJie"
    const val githubRepoName = "jianyue"
    const val githubReleasesUrl = "$githubRepo/releases/latest"
    const val githubLatestReleaseApi =
        "https://api.github.com/repos/$githubOwner/$githubRepoName/releases/latest"
    const val licenseSpdxId = "LGPL-2.1-or-later"
    const val licenseUrl = "https://www.gnu.org/licenses/old-licenses/lgpl-2.1"
    const val privacyPolicyUrl = "https://fcitx5-android.github.io/privacy/"
    const val faqUrl = "https://fcitx5-android.github.io/faq/"
}
