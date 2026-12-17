package com.tvkat4.tv;

import com.tvkat4.tv.data.EpgRepository;
import com.tvkat4.tv.model.EpgProgram;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class EpgRepositoryTest {

    @Test
    public void parseXmltvTimeMs_handlesUtcAndPositiveOffsets() {
        long utcMs = EpgRepository.parseXmltvTimeMs("20261217130000 UTC");
        long vnMs = EpgRepository.parseXmltvTimeMs("20261217200000 +0700");
        assertTrue(utcMs > 0);
        assertEquals(utcMs, vnMs);
    }

    @Test
    public void parseXmltvStream_filtersByTargetChannelsAndTimeWindow() throws Exception {
        long start1 = EpgRepository.parseXmltvTimeMs("20261217190000 +0700");
        long stop1 = EpgRepository.parseXmltvTimeMs("20261217200000 +0700");
        long stop2 = EpgRepository.parseXmltvTimeMs("20261217210000 +0700");

        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<tv>\n"
                + "  <programme start=\"20261217190000 +0700\" stop=\"20261217200000 +0700\" channel=\"vtv1\">\n"
                + "    <title>Thời sự 19h</title>\n"
                + "  </programme>\n"
                + "  <programme start=\"20261217200000 +0700\" stop=\"20261217210000 +0700\" channel=\"vtv1\">\n"
                + "    <title>Phim truyện</title>\n"
                + "  </programme>\n"
                + "  <programme start=\"20261210100000 +0700\" stop=\"20261210110000 +0700\" channel=\"vtv1\">\n"
                + "    <title>Old Out Of Window</title>\n"
                + "  </programme>\n"
                + "  <programme start=\"20261217190000 +0700\" stop=\"20261217200000 +0700\" channel=\"other_channel\">\n"
                + "    <title>Should Be Filtered Out</title>\n"
                + "  </programme>\n"
                + "</tv>";

        Set<String> targets = new HashSet<>(Collections.singletonList("vtv1"));
        Map<String, List<EpgProgram>> map = EpgRepository.parseXmltvStream(
                new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)),
                targets,
                start1 - 3600_000L,
                stop2 + 3600_000L
        );

        assertEquals(1, map.size());
        assertFalse(map.containsKey("other_channel"));
        List<EpgProgram> vtv1 = map.get("vtv1");
        assertNotNull(vtv1);
        assertEquals(2, vtv1.size());
        assertEquals("Thời sự 19h", vtv1.get(0).title);
        assertEquals(stop1, vtv1.get(0).stopMs);
        assertEquals("Phim truyện", vtv1.get(1).title);
    }
}
