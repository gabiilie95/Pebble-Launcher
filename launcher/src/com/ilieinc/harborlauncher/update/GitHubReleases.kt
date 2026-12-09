package com.ilieinc.harborlauncher.update

import com.ilieinc.harborlauncher.update.core.ReleaseAsset
import com.ilieinc.harborlauncher.update.core.ReleaseInfo
import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody
import org.json.JSONArray
import org.json.JSONObject

/** Reads a public repository's GitHub Releases without credentials. */
class GitHubReleases(private val repo: String) {

    /** Thrown for a 404, which is what a private or missing repository answers. */
    class NotFoundException(message: String) : IOException(message)

    fun list(): List<ReleaseInfo> {
        val request = Request.Builder()
            .url("https://api.github.com/repos/$repo/releases?per_page=30")
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .build()
        client.newCall(request).execute().use { response ->
            if (response.code == 404) throw NotFoundException("No releases readable at $repo")
            if (!response.isSuccessful) throw IOException("GitHub answered ${response.code}")
            return parse(response.body.string())
        }
    }

    /** Opens the asset for download. The caller closes the body. */
    fun open(asset: ReleaseAsset): ResponseBody {
        val request = Request.Builder().url(asset.browserDownloadUrl).build()
        val response = client.newCall(request).execute()
        if (!response.isSuccessful) {
            response.close()
            throw IOException("Download answered ${response.code}")
        }
        return response.body
    }

    companion object {
        private val client by lazy {
            OkHttpClient.Builder()
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .build()
        }

        fun parse(json: String): List<ReleaseInfo> {
            val array = JSONArray(json)
            return (0 until array.length()).map { i -> parseRelease(array.getJSONObject(i)) }
        }

        private fun parseRelease(o: JSONObject): ReleaseInfo {
            val assets = o.optJSONArray("assets") ?: JSONArray()
            return ReleaseInfo(
                tag = o.optString("tag_name"),
                name = o.optString("name"),
                prerelease = o.optBoolean("prerelease"),
                draft = o.optBoolean("draft"),
                targetCommitish = o.optString("target_commitish"),
                publishedAt = o.optString("published_at"),
                body = o.optString("body"),
                assets = (0 until assets.length()).map { j ->
                    val a = assets.getJSONObject(j)
                    ReleaseAsset(
                        name = a.optString("name"),
                        browserDownloadUrl = a.optString("browser_download_url"),
                        apiUrl = a.optString("url"),
                        size = a.optLong("size"),
                        sha256 = a.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")?.lowercase(),
                    )
                },
            )
        }
    }
}
