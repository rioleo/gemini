package com.geminicharm.tools

import android.content.Intent
import android.provider.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LunaActionEngineSettingsPlanTest {

    @Test
    fun resolvesAppBatteryAndPowerSavingToUnrestrictedFallbackChain() {
        val plan = LunaActionEngine.resolveSettingsPlan("app_battery")
        assertEquals("app_battery", plan.canonicalSection)
        assertEquals(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, plan.actions.first())
        assertTrue(Settings.ACTION_APPLICATION_DETAILS_SETTINGS in plan.actions)
        assertTrue(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS in plan.actions)
        assertTrue(Settings.ACTION_SETTINGS in plan.actions)
        assertTrue(Settings.ACTION_APPLICATION_DETAILS_SETTINGS in plan.perAppActions)

        val alias = LunaActionEngine.resolveSettingsPlan("power saving")
        assertEquals("app_battery", alias.canonicalSection)
    }

    @Test
    fun resolvesRawAndroidSettingsActionsAndCommonSections() {
        val appDetails = LunaActionEngine.resolveSettingsPlan(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
        assertEquals("app_info", appDetails.canonicalSection)
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, appDetails.actions.first())

        val wifi = LunaActionEngine.resolveSettingsPlan("wifi")
        assertEquals("wifi", wifi.canonicalSection)
        assertEquals(Settings.ACTION_WIFI_SETTINGS, wifi.actions.first())

        val sound = LunaActionEngine.resolveSettingsPlan("audio")
        assertEquals("sound", sound.canonicalSection)
        assertEquals(Settings.ACTION_SOUND_SETTINGS, sound.actions.first())

        val battery = LunaActionEngine.resolveSettingsPlan("battery")
        assertEquals("battery", battery.canonicalSection)
        assertEquals(Intent.ACTION_POWER_USAGE_SUMMARY, battery.actions.first())

        val notifs = LunaActionEngine.resolveSettingsPlan("notifications")
        assertEquals("notifications", notifs.canonicalSection)
        assertTrue(Settings.ACTION_APP_NOTIFICATION_SETTINGS in notifs.perAppActions)

        val general = LunaActionEngine.resolveSettingsPlan("other_random_section")
        assertEquals("general", general.canonicalSection)
        assertEquals(listOf(Settings.ACTION_SETTINGS), general.actions)

        val unknownSources = LunaActionEngine.resolveSettingsPlan("unknown_sources")
        assertEquals("unknown_sources", unknownSources.canonicalSection)
        assertEquals(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, unknownSources.actions.first())
    }
}
