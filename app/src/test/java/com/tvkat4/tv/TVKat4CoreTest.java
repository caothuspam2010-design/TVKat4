package com.tvkat4.tv;

import androidx.media3.common.MimeTypes;
import com.tvkat4.tv.data.ChannelRepository;
import com.tvkat4.tv.model.Channel;
import com.tvkat4.tv.player.TVPlayerManager;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class TVKat4CoreTest {

    private File locateAssetM3u() {
        File direct = new File("src/main/assets/channels_default.m3u");
        if (direct.exists()) return direct;
        return new File("app/src/main/assets/channels_default.m3u");
    }

    @Test
    public void matchesChannelKey_respectsWordAndDigitBoundaries() {
        assertTrue(ChannelRepository.matchesChannelKey("VTV1", "VTV1"));
        assertTrue(ChannelRepository.matchesChannelKey("VTV1 HD - Thời sự", "VTV1"));
        assertTrue(ChannelRepository.matchesChannelKey("VTV 1 HD", "VTV1"));
        assertTrue(ChannelRepository.matchesChannelKey("VTV3 4K", "VTV3"));
        assertTrue(ChannelRepository.matchesChannelKey("VTV5 Tây Nam Bộ", "VTV5TAYNAMBO"));
        assertTrue(ChannelRepository.matchesChannelKey("HTV Thể Thao", "HTVTHETHAO"));
        assertTrue(ChannelRepository.matchesChannelKey("THVL1 - Báo và PTTH Vĩnh Long", "THVL1"));

        // Must NOT match substring inside unrelated words or longer channel numbers
        assertFalse(ChannelRepository.matchesChannelKey("Thairath TV 32", "HTV3"));
        assertFalse(ChannelRepository.matchesChannelKey("VTV10", "VTV1"));
        assertFalse(ChannelRepository.matchesChannelKey("VTV12", "VTV1"));
        assertFalse(ChannelRepository.matchesChannelKey("THVL2", "THVL1"));
    }

    @Test
    public void parseAssetM3u_parsesAllChannelsWithMetadataAndNoFalseBackups() throws Exception {
        File assetFile = locateAssetM3u();
        assertTrue("Expected bundled asset M3U at " + assetFile.getPath(), assetFile.exists());

        List<Channel> channels;
        try (InputStream is = new FileInputStream(assetFile)) {
            channels = ChannelRepository.parseM3uWithDefaultBackups(is);
        }

        assertEquals(520, channels.size());

        Map<String, Channel> byName = new HashMap<>();
        for (int i = 0; i < channels.size(); i++) {
            Channel c = channels.get(i);
            assertEquals(i + 1, c.getNumber());
            byName.put(c.getName(), c);
        }

        // Thairath TV 32 must retain its own stream URL (never hijacked by HTV3 backup)
        Channel thairath = byName.get("Thairath TV 32");
        assertNotNull(thairath);
        assertFalse(thairath.getStreamUrl().contains("HTV3"));

        // TV360+1 and TV360+2 must capture Dalvik UA, mpd manifest type, and ClearKey license
        Channel tv360_1 = byName.get("TV360+1");
        assertNotNull(tv360_1);
        assertEquals("Dalvik/2.1.0", tv360_1.getUserAgent());
        assertEquals("mpd", tv360_1.getManifestType());
        assertEquals("clearkey", tv360_1.getLicenseType());
        assertEquals("47404f622db3536c867b2545581aadb4:9fbdc12cfe74564fd4329baa6a6d1968", tv360_1.getLicenseKey());

        Channel tv360_2 = byName.get("TV360+2");
        assertNotNull(tv360_2);
        assertEquals("mpd", tv360_2.getManifestType());
        assertEquals("clearkey", tv360_2.getLicenseType());

        // TV360+9 follows TV360+8 (which had ClearKey) and must NOT inherit TV360+8's ClearKey license
        Channel tv360_9 = byName.get("TV360+9");
        assertNotNull(tv360_9);
        assertEquals("Dalvik/2.1.0", tv360_9.getUserAgent());
        assertEquals("", tv360_9.getLicenseType());
        assertEquals("", tv360_9.getLicenseKey());

        // TV Chosun and KGTV referer headers (both spellings)
        Channel chosun = byName.get("TV Chosun");
        assertNotNull(chosun);
        assertEquals("http://broadcast.tvchosun.com/onair/on.cstv", chosun.getReferrer());
    }

    @Test
    public void parseM3u_handlesBomTypoInpustreamAndOrphanExtinf() throws Exception {
        String sample = "\uFEFF#EXTM3U\n"
                + "#EXTINF:-1 group-title=\"LIVE\", Orphan Entry Without Url\n"
                + "#EXTVLCOPT:http-user-agent=WrongAgent\n"
                + "#EXTINF:-1 group-title=\"VTV\", VTV1\n"
                + "#EXTVLCOPT:http-user-agent=CustomUA\n"
                + "#EXTVLCOPT:http-user-referer=https://example.org/\n"
                + "#KODIPROP:inpustream.adaptive.manifest_type=mpd\n"
                + "#KODIPROP:inputstream.adaptive.license_type=clearkey\n"
                + "#KODIPROP:inputstream.adaptive.license_key=47404f622db3536c867b2545581aadb4:9fbdc12cfe74564fd4329baa6a6d1968\n"
                + "https://cdn.example.com/stream\n";

        List<Channel> channels = ChannelRepository.parseM3uWithDefaultBackups(
                new ByteArrayInputStream(sample.getBytes(StandardCharsets.UTF_8)));

        assertEquals(1, channels.size());
        Channel c = channels.get(0);
        assertEquals("VTV1", c.getName());
        assertEquals("CustomUA", c.getUserAgent());
        assertEquals("https://example.org/", c.getReferrer());
        assertEquals("mpd", c.getManifestType());
        assertEquals("clearkey", c.getLicenseType());
        assertEquals("https://cdn.example.com/stream", c.getPropsUrl());
        assertTrue(c.getBackupUrls().contains("https://cdn.example.com/stream"));
    }

    @Test
    public void inferStreamMimeType_prefersDashForTv360MpdAndLeavesFlvAuto() {
        assertEquals(MimeTypes.APPLICATION_MPD,
                TVPlayerManager.inferStreamMimeType("https://vmttv.dpdns.org/tv360/?id=tv360-2", "mpd"));
        assertEquals(MimeTypes.APPLICATION_MPD,
                TVPlayerManager.inferStreamMimeType("https://vmttv.dpdns.org/tv360/mpd.php?id=2554&cdn=1", ""));
        assertEquals(MimeTypes.APPLICATION_M3U8,
                TVPlayerManager.inferStreamMimeType("http://vtvgolivepre-vtv02.vtvdigital.vn/hls/vtv/live/vtv1__vtv720p-h264/index.m3u8", ""));
        assertNull(TVPlayerManager.inferStreamMimeType("https://live2.zktsva.app/live/304565.flv", ""));
    }

    @Test
    public void buildClearKeyJson_convertsHexPairAndPreservesJwk() {
        String json = TVPlayerManager.buildClearKeyJson("47404f622db3536c867b2545581aadb4:9fbdc12cfe74564fd4329baa6a6d1968");
        assertEquals(
                "{\"keys\":[{\"kty\":\"oct\",\"k\":\"n73BLP50Vk_UMpuqam0ZaA\",\"kid\":\"R0BPYi2zU2yGeyVFWBqttA\"}],\"type\":\"temporary\"}",
                json
        );

        String prebuiltJwk = "{\"keys\":[{\"kty\":\"oct\",\"k\":\"abc\",\"kid\":\"def\"}],\"type\":\"temporary\"}";
        assertEquals(prebuiltJwk, TVPlayerManager.buildClearKeyJson(prebuiltJwk));

        assertNull(TVPlayerManager.buildClearKeyJson(""));
        assertNull(TVPlayerManager.buildClearKeyJson("invalid-no-colon"));
        assertNull(TVPlayerManager.buildClearKeyJson("zz:9f"));
    }

    @Test
    public void parseM3uHeaderEpgUrl_extractsUrlTvg() {
        assertEquals(
                "https://lichphatsong.io.vn/epg.xml",
                ChannelRepository.parseM3uHeaderEpgUrl("#EXTM3U url-tvg=\"https://lichphatsong.io.vn/epg.xml\"")
        );
        assertEquals("", ChannelRepository.parseM3uHeaderEpgUrl("#EXTM3U"));
    }

    @Test
    public void filterChannels_supportsAccentInsensitiveVietnameseSearchAndCategories() {
        Channel vtv1 = new Channel(1, "vtv1", "VTV1 HD", "VTV", "http://a");
        Channel thvl1 = new Channel(2, "thvl1", "THVL1 - Vĩnh Long", "Địa phương", "http://b");
        thvl1.setFavorite(true);
        List<Channel> all = java.util.Arrays.asList(vtv1, thvl1);

        List<Channel> searchRes = ChannelRepository.filterChannels(all, ChannelRepository.CATEGORY_ALL, "vinh long", null);
        assertEquals(1, searchRes.size());
        assertEquals("thvl1", searchRes.get(0).getId());

        List<Channel> favRes = ChannelRepository.filterChannels(all, ChannelRepository.CATEGORY_FAVORITES, "", null);
        assertEquals(1, favRes.size());
        assertEquals("thvl1", favRes.get(0).getId());
    }

    @Test
    public void parseBackupMapJson_parsesNormalizedChannelKeys() {
        String json = "{\"VTV 1\":[\"https://b1.example.com/vtv1.m3u8\",\"https://b2.example.com/vtv1.m3u8\"]}";
        Map<String, List<String>> map = ChannelRepository.parseBackupMapJson(json);
        assertTrue(map.containsKey("VTV1"));
        assertEquals(2, map.get("VTV1").size());
    }
}
