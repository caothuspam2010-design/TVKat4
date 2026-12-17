package com.tvkat4.tv;

import com.tvkat4.tv.util.AppUpdateManager;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class AppUpdateManagerTest {

    @Test
    public void resolveEndpointUrl_normalizesOwnerRepoAndGithubUrls() {
        assertEquals(
                "https://api.github.com/repos/myuser/TVKat4/releases/latest",
                AppUpdateManager.resolveEndpointUrl("myuser/TVKat4")
        );
        assertEquals(
                "https://api.github.com/repos/myuser/TVKat4/releases/latest",
                AppUpdateManager.resolveEndpointUrl("https://github.com/myuser/TVKat4/")
        );
        assertEquals(
                "https://raw.githubusercontent.com/myuser/TVKat4/main/version.json",
                AppUpdateManager.resolveEndpointUrl("https://raw.githubusercontent.com/myuser/TVKat4/main/version.json")
        );
    }

    @Test
    public void parseUpdateResponse_handlesGithubReleaseAndCustomManifest() {
        String ghJson = "{"
                + "\"tag_name\":\"v1.5.2\","
                + "\"body\":\"Fix EPG\","
                + "\"assets\":[{\"name\":\"TVKat4-v1.5.2-release.apk\",\"size\":6500000,"
                + "\"browser_download_url\":\"https://github.com/u/r/releases/download/v1.5.2/app.apk\"}]"
                + "}";
        AppUpdateManager.UpdateInfo ghInfo = AppUpdateManager.parseUpdateResponse(ghJson, 14, "1.5.0");
        assertNotNull(ghInfo);
        assertTrue(ghInfo.hasUpdate);
        assertEquals("1.5.2", ghInfo.versionName);
        assertEquals("https://github.com/u/r/releases/download/v1.5.2/app.apk", ghInfo.apkUrl);

        AppUpdateManager.UpdateInfo sameInfo = AppUpdateManager.parseUpdateResponse(ghJson, 15, "1.5.2");
        assertNotNull(sameInfo);
        assertFalse(sameInfo.hasUpdate);

        String customJson = "{\"versionCode\":16,\"versionName\":\"1.6.0\",\"apkUrl\":\"https://example.com/tvkat4.apk\",\"notes\":\"New\"}";
        AppUpdateManager.UpdateInfo customInfo = AppUpdateManager.parseUpdateResponse(customJson, 14, "1.5.0");
        assertNotNull(customInfo);
        assertTrue(customInfo.hasUpdate);
        assertEquals(16, customInfo.versionCode);
    }
}
