package dev.omalauncher.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionsTest {
    @Test
    fun android10HasNoNotificationQuestionOrAlarmsPage() {
        val list = Permission.available(29, fullControl = false, homeRole = true)
        assertFalse(Permission.Notifications in list)
        assertFalse(Permission.Alarms in list)
        assertTrue(Permission.Microphone in list)
    }

    @Test
    fun alarmsFromAndroid12AndNotificationsFrom13() {
        assertTrue(Permission.Alarms in Permission.available(31, fullControl = false, homeRole = true))
        assertFalse(Permission.Notifications in Permission.available(32, fullControl = false, homeRole = true))
        assertTrue(Permission.Notifications in Permission.available(33, fullControl = false, homeRole = true))
    }

    @Test
    fun phoneControlOnlyInBuildsWithTheAgentService() {
        assertFalse(Permission.PhoneControl in Permission.available(37, fullControl = false, homeRole = true))
        assertEquals(Permission.entries, Permission.available(37, fullControl = true, homeRole = true))
    }

    @Test
    fun homeAppIsAskedLastAndOnlyWhereThePhoneHasTheRole() {
        assertEquals(Permission.Home, Permission.available(33, fullControl = false, homeRole = true).last())
        assertFalse(Permission.Home in Permission.available(33, fullControl = false, homeRole = false))
    }
}
