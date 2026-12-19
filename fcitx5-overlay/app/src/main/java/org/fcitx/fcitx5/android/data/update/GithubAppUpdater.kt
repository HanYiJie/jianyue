/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 JianYue Contributors
 */
package org.fcitx.fcitx5.android.data.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import org.fcitx.fcitx5.android.BuildConfig
import org.fcitx.fcitx5.android.utils.Const
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Check / download JianYue APK from GitHub Releases (no self-hosted server).
 *
 * Expects a Release asset named like `jianyue-app-arm64-debug.apk`
 * (not the RIME plugin). Tag should be semver, e.g. `1.0.3` or `v1.0.3`.
 */
object GithubAppUpdater {

    data class ReleaseInfo(
        val tag: String,
        val version: String,
        val name: String,
        val body: String,
        val htmlUrl: String,
        val apkName: String,
        val apkUrl: String,
        val apkSize: Long,
    )

    sealed class CheckResult {
        data class UpToDate(val current: String) : CheckResult()
        data class UpdateAvailable(val release: ReleaseInfo) : CheckResult()
        data class NoApkAsset(val release: ReleaseInfo) : CheckResult()
        data class Error(val message: String) : CheckResult()
    }

    fun currentVersionName(): String = BuildConfig.VERSION_NAME

    fun checkLatest(): CheckResult {
        return try {
            val json = httpGetText(Const.githubLatestReleaseApi)
                ?: return CheckResult.Error("无法连接 GitHub，请检查网络或代理")
            val obj = JSONObject(json)
            val tag = obj.optString("tag_name").ifBlank {
                return CheckResult.Error("Release 没有版本号")
            }
            val version = normalizeVersion(tag)
            val current = normalizeVersion(currentVersionName())
            val release = ReleaseInfo(
                tag = tag,
                version = version,
                name = obj.optString("name").ifBlank { tag },
                body = obj.optString("body").orEmpty(),
                htmlUrl = obj.optString("html_url").ifBlank { Const.githubReleasesUrl },
                apkName = "",
                apkUrl = "",
                apkSize = 0L,
            )
            val asset = pickAppApk(obj.optJSONArray("assets"))
                ?: return if (compareSemver(version, current) > 0) {
                    CheckResult.NoApkAsset(release)
                } else {
                    CheckResult.UpToDate(currentVersionName())
                }
            val withApk = release.copy(
                apkName = asset.first,
                apkUrl = asset.second,
                apkSize = asset.third,
            )
            if (compareSemver(version, current) > 0) {
                CheckResult.UpdateAvailable(withApk)
            } else {
                CheckResult.UpToDate(currentVersionName())
            }
        } catch (e: Exception) {
            CheckResult.Error(e.message?.takeIf { it.isNotBlank() } ?: "检查更新失败")
        }
    }

    fun downloadApk(context: Context, release: ReleaseInfo, onProgress: ((Int) -> Unit)? = null): File {
        require(release.apkUrl.isNotBlank()) { "没有下载地址" }
        val dir = File(context.cacheDir, "updates").apply {
            mkdirs()
            listFiles()?.forEach { it.delete() }
        }
        val safeName = release.apkName.ifBlank { "jianyue-update.apk" }.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val target = File(dir, safeName)
        httpDownload(release.apkUrl, target, onProgress)
        return target
    }

    /** Returns false if we had to send the user to “install unknown apps” settings. */
    fun installApk(context: Context, apk: File): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            return false
        }
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.update.fileprovider",
            apk,
        )
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        return true
    }

    fun openReleasesPage(context: Context, url: String = Const.githubReleasesUrl) {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    /** Strip leading `v` / build suffixes → `1.0.3`. */
    fun normalizeVersion(raw: String): String {
        var s = raw.trim()
        if (s.startsWith("v", ignoreCase = true) && s.length > 1 && s[1].isDigit()) {
            s = s.substring(1)
        }
        // Drop -debug / -arm64 etc.
        s = s.substringBefore('-').substringBefore('+').substringBefore('_')
        return s
    }

    /** @return >0 if a newer than b */
    fun compareSemver(a: String, b: String): Int {
        val pa = a.split('.').map { it.toIntOrNull() ?: 0 }
        val pb = b.split('.').map { it.toIntOrNull() ?: 0 }
        val n = maxOf(pa.size, pb.size)
        for (i in 0 until n) {
            val da = pa.getOrElse(i) { 0 }
            val db = pb.getOrElse(i) { 0 }
            if (da != db) return da.compareTo(db)
        }
        return 0
    }

    private fun pickAppApk(assets: org.json.JSONArray?): Triple<String, String, Long>? {
        if (assets == null || assets.length() == 0) return null
        data class Asset(val name: String, val url: String, val size: Long)

        val list = buildList {
            for (i in 0 until assets.length()) {
                val o = assets.optJSONObject(i) ?: continue
                val name = o.optString("name")
                val url = o.optString("browser_download_url")
                if (!name.endsWith(".apk", ignoreCase = true) || url.isBlank()) continue
                val lower = name.lowercase()
                if ("plugin" in lower || "rime" in lower) continue
                add(Asset(name, url, o.optLong("size")))
            }
        }
        if (list.isEmpty()) return null
        val preferred = list.firstOrNull { it.name.equals("jianyue-app-arm64-debug.apk", true) }
            ?: list.firstOrNull { "jianyue-app" in it.name.lowercase() }
            ?: list.firstOrNull { "jianyue" in it.name.lowercase() && "arm64" in it.name.lowercase() }
            ?: list.first()
        return Triple(preferred.name, preferred.url, preferred.size)
    }

    private fun httpGetText(url: String): String? {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 20_000
            instanceFollowRedirects = true
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "JianYue-IME/${BuildConfig.VERSION_NAME}")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        }
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code == 404) {
                throw IllegalStateException("还没有发布更新（GitHub Release 不存在）")
            }
            if (code !in 200..299) {
                throw IllegalStateException("GitHub 返回 $code")
            }
            body
        } finally {
            conn.disconnect()
        }
    }

    private fun httpDownload(url: String, target: File, onProgress: ((Int) -> Unit)?) {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 120_000
            instanceFollowRedirects = true
            setRequestProperty("Accept", "application/octet-stream")
            setRequestProperty("User-Agent", "JianYue-IME/${BuildConfig.VERSION_NAME}")
        }
        try {
            if (conn.responseCode !in 200..299) {
                throw IllegalStateException("下载失败（HTTP ${conn.responseCode}）")
            }
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: -1L
            conn.inputStream.use { input ->
                target.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var got = 0L
                    var lastPct = -1
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        got += n
                        if (total > 0 && onProgress != null) {
                            val pct = ((got * 100) / total).toInt().coerceIn(0, 100)
                            if (pct != lastPct) {
                                lastPct = pct
                                onProgress(pct)
                            }
                        }
                    }
                }
            }
            if (target.length() < 1024) {
                target.delete()
                throw IllegalStateException("下载的文件过小，可能不是有效安装包")
            }
        } finally {
            conn.disconnect()
        }
    }
}
