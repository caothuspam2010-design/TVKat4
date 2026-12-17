package com.tvkat4.tv;

import com.tvkat4.tv.data.AppSettings;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;

public class AppSettingsTest {

    @Test
    public void mergeOrderedUnique_promotesItemDeduplicatesAndCapsSize() {
        List<String> initial = Arrays.asList("vtv1", "vtv2", "vtv3", "htv7");
        List<String> updated = AppSettings.mergeOrderedUnique(initial, "vtv3", 3);

        assertEquals(Arrays.asList("vtv3", "vtv1", "vtv2"), updated);
    }
}
