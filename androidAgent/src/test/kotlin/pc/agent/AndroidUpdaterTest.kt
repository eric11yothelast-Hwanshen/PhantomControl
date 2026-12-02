package pc.agent

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AndroidUpdaterTest {

    @Test
    fun versionComparisonAndSha256FailClosedWork() {
        assertTrue(AndroidReleaseParser.isNewer("v0.2.0", "0.1.1"))
        assertFalse(AndroidReleaseParser.isNewer("0.1.1", "0.1.1"))

        val temp = Files.createTempFile("pc-apk-test", ".apk").toFile()
        try {
            temp.writeText("fake-apk-bytes")
            val sha = AndroidReleaseParser.computeSha256(temp)
            assertTrue(AndroidReleaseParser.verifySha256FailClosed(temp, "$sha  app-release.apk"))
            assertFalse(AndroidReleaseParser.verifySha256FailClosed(temp, "deadbeef"))
            assertFalse(AndroidReleaseParser.verifySha256FailClosed(temp, null))
        } finally {
            temp.delete()
        }
    }

    @Test
    fun releaseParserSeparatesStableAndBetaChannels() {
        val json = """
            [
              {
                "tag_name": "v0.2.0-beta.1",
                "prerelease": true,
                "draft": false,
                "html_url": "https://github.com/o/r/releases/tag/v0.2.0-beta.1",
                "assets": [
                  {"name": "app-release.apk", "browser_download_url": "https://dl/beta.apk"},
                  {"name": "app-release.apk.sha256", "browser_download_url": "https://dl/beta.apk.sha256"}
                ]
              },
              {
                "tag_name": "v0.2.0",
                "prerelease": false,
                "draft": false,
                "html_url": "https://github.com/o/r/releases/tag/v0.2.0",
                "assets": [
                  {"name": "app-release.apk", "browser_download_url": "https://dl/stable.apk"}
                ]
              }
            ]
        """.trimIndent()

        val stable = assertNotNull(AndroidReleaseParser.parseRelease(json, "stable"))
        assertEquals("v0.2.0", stable.tagName)
        assertEquals("https://dl/stable.apk", stable.apkDownloadUrl)

        val beta = assertNotNull(AndroidReleaseParser.parseRelease(json, "beta"))
        assertEquals("v0.2.0-beta.1", beta.tagName)
        assertEquals("https://dl/beta.apk.sha256", beta.apkSha256Url)
    }
}
