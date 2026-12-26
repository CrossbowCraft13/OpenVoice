package io.github.crossbowcraft13.openvoice.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseTest {
    private fun release(version: String) = Release(version, "https://example.com/a.apk", "ab", 1)

    @Test fun comparesVersionsAsNumbers() {
        assertTrue(release("2.0.1").isNewerThan("2.0.0"))
        assertTrue(release("2.10.0").isNewerThan("2.9.9"))
        assertTrue(release("3").isNewerThan("2.9"))
        assertFalse(release("2.0").isNewerThan("2.0.0"))
        assertFalse(release("2.0.0").isNewerThan("2.0.0"))
        assertFalse(release("1.9.9").isNewerThan("2.0.0"))
    }

    @Test fun readsGitHub() {
        val json = """{"tag_name":"v2.1.0","assets":[
            {"name":"SHA256SUMS.txt","size":90,"digest":"sha256:00","browser_download_url":"https://example.com/sums"},
            {"name":"OpenVoice-2.1.0.apk","size":65944266,"digest":"sha256:db5e","browser_download_url":"https://example.com/2.1.0.apk"}]}"""
        val release = Release.fromGitHub(json)!!
        assertEquals(Release("2.1.0", "https://example.com/2.1.0.apk", "db5e", 65944266), release)
        assertEquals(release, Release.fromJson(release.toJson()))
    }

    @Test fun ignoresReleasesItCannotUse() {
        assertNull(Release.fromGitHub("""{"tag_name":"v2.1.0","assets":[]}"""))
        assertNull(Release.fromGitHub("""{"tag_name":"nightly","assets":[]}"""))
        val unchecked = """{"tag_name":"v2.1.0","assets":[{"name":"a.apk","size":1,"digest":null,"browser_download_url":"https://example.com/a"}]}"""
        assertNull(Release.fromGitHub(unchecked))
    }
}
