package io.github.crossbowcraft13.openvoice.update

import org.json.JSONObject

/** A published version of OpenVoice and where to get its APK. */
data class Release(val version: String, val url: String, val sha256: String, val bytes: Long) {

    fun isNewerThan(installed: String): Boolean {
        val mine = numbers(version) ?: return false
        val theirs = numbers(installed) ?: return false
        for (i in 0 until maxOf(mine.size, theirs.size)) {
            val difference = mine.getOrElse(i) { 0 }.compareTo(theirs.getOrElse(i) { 0 })
            if (difference != 0) return difference > 0
        }
        return false
    }

    fun toJson(): String =
        JSONObject().put("version", version).put("url", url).put("sha256", sha256).put("bytes", bytes).toString()

    companion object {
        fun fromJson(json: String) = JSONObject(json).run {
            Release(getString("version"), getString("url"), getString("sha256"), getLong("bytes"))
        }

        /** Reads GitHub's description of a release. Null when it has no APK that can be checked. */
        fun fromGitHub(json: String): Release? {
            val release = JSONObject(json)
            val version = release.getString("tag_name").removePrefix("v")
            if (numbers(version) == null) return null
            val assets = release.getJSONArray("assets")
            val apk = (0 until assets.length()).map(assets::getJSONObject).firstOrNull { it.getString("name").endsWith(".apk") }
            val digest = apk?.optString("digest").orEmpty()
            if (apk == null || !digest.startsWith("sha256:")) return null
            return Release(version, apk.getString("browser_download_url"), digest.removePrefix("sha256:"), apk.getLong("size"))
        }

        private fun numbers(version: String): List<Int>? =
            version.split('.').map { it.toIntOrNull() ?: return null }
    }
}
