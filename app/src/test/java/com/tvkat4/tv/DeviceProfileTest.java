package com.tvkat4.tv;

import com.tvkat4.tv.util.DeviceProfile;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class DeviceProfileTest {

    @Test
    public void kitKatLowRamSelectsSafe720pAndLegacyTls() {
        DeviceProfile profile = DeviceProfile.compute(19, true, 96);
        assertTrue(profile.lowEnd);
        assertEquals(1280, profile.defaultMaxWidth);
        assertEquals(720, profile.defaultMaxHeight);
        assertEquals(30, profile.defaultMaxFps);
        assertEquals(12 * 1024 * 1024, profile.targetBufferBytes);
        assertTrue(profile.defaultLegacyTls);
        assertTrue(profile.defaultTextureSurface);
    }

    @Test
    public void modernHighRamBoxUnlocksFullResolutionAndStrictTls() {
        DeviceProfile profile = DeviceProfile.compute(30, false, 256);
        assertFalse(profile.lowEnd);
        assertEquals(Integer.MAX_VALUE, profile.defaultMaxWidth);
        assertEquals(Integer.MAX_VALUE, profile.defaultMaxHeight);
        assertEquals(60, profile.defaultMaxFps);
        assertEquals(24 * 1024 * 1024, profile.targetBufferBytes);
        assertFalse(profile.defaultLegacyTls);
        assertFalse(profile.defaultTextureSurface);
    }
}
