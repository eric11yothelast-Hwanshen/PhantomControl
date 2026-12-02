package pc.core

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopUpdaterTest {

    @Test
    fun versionComparisonHandlesSemverAndPrerelease() {
        assertTrue(ReleaseUpdateUtils.isNewer("v0.2.0", "0.1.1"))
        assertTrue(ReleaseUpdateUtils.isNewer("0.2.0", "0.2.0-rc1"))
        assertFalse(ReleaseUpdateUtils.isNewer("0.1.1", "0.2.0"))
        assertFalse(ReleaseUpdateUtils.isNewer("v0.2.0", "0.2.0"))
        assertTrue(ReleaseUpdateUtils.isNewer("1.0.0", "0.9.9"))
    }

    @Test
    fun sha256VerificationIsFailClosed() {
        val temp = Files.createTempFile("pc-sha-test", ".bin").toFile()
        try {
            temp.writeText("phantomcontrol-installer-payload")
            val validHash = ReleaseUpdateUtils.computeSha256(temp)

            assertTrue(ReleaseUpdateUtils.verifySha256FailClosed(temp, "$validHash  PhantomControl-Setup-0.2.0.exe"))
            assertFalse(ReleaseUpdateUtils.verifySha256FailClosed(temp, "0".repeat(64)))
            assertFalse(ReleaseUpdateUtils.verifySha256FailClosed(temp, null))
            assertFalse(ReleaseUpdateUtils.verifySha256FailClosed(temp, "not-a-hash"))
        } finally {
            temp.delete()
        }
    }

    @Test
    fun releaseParserFiltersChannelAndMatchesInstallerPattern() {
        val releasesJson = """
            [
              {
                "tag_name": "v0.3.0-beta.1",
                "prerelease": true,
                "draft": false,
                "html_url": "https://github.com/o/r/releases/tag/v0.3.0-beta.1",
                "assets": [
                  {"name": "PhantomControl-Setup-0.3.0-beta.1.exe", "browser_download_url": "https://dl/setup-beta.exe"},
                  {"name": "PhantomControl-Setup-0.3.0-beta.1.exe.sha256", "browser_download_url": "https://dl/setup-beta.exe.sha256"}
                ]
              },
              {
                "tag_name": "v0.2.0",
                "prerelease": false,
                "draft": false,
                "html_url": "https://github.com/o/r/releases/tag/v0.2.0",
                "assets": [
                  {"name": "PhantomControl-Setup-0.2.0.exe", "browser_download_url": "https://dl/setup-020.exe"},
                  {"name": "PhantomControl-Setup-0.2.0.exe.sha256", "browser_download_url": "https://dl/setup-020.exe.sha256"}
                ]
              }
            ]
        """.trimIndent()

        // stable 通道必須排除 prerelease，取 v0.2.0
        val stable = assertNotNull(ReleaseUpdateUtils.parseDesktopRelease(releasesJson, "stable"))
        assertEquals("v0.2.0", stable.tagName)
        assertEquals("PhantomControl-Setup-0.2.0.exe", stable.installerAssetName)
        assertEquals("https://dl/setup-020.exe.sha256", stable.sha256DownloadUrl)

        // beta 通道取最新含 prerelease
        val beta = assertNotNull(ReleaseUpdateUtils.parseDesktopRelease(releasesJson, "beta"))
        assertEquals("v0.3.0-beta.1", beta.tagName)
        assertTrue(beta.prerelease)

        // 缺少 .sha256 時 sha256DownloadUrl 為 null
        val noShaJson = """
            {
              "tag_name": "v0.2.1",
              "prerelease": false,
              "draft": false,
              "html_url": "https://github.com/o/r/releases/tag/v0.2.1",
              "assets": [
                {"name": "PhantomControl-Setup-0.2.1.exe", "browser_download_url": "https://dl/setup-021.exe"}
              ]
            }
        """.trimIndent()
        val manual = assertNotNull(ReleaseUpdateUtils.parseDesktopRelease(noShaJson, "stable"))
        assertNull(manual.sha256DownloadUrl)
    }
}
