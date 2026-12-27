package com.example

import android.content.Context
import android.view.View
import android.view.WindowManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `read string from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertTrue("Expected non-blank app_name", appName.isNotBlank())
    }

    @Test
    fun `centralized launch skips setup screen and hides student server settings button`() {
        val activity = Robolectric.buildActivity(MainActivity::class.java)
            .create()
            .start()
            .resume()
            .get()

        val setupOverlay = activity.findViewById<View>(R.id.setupOverlay)
        assertEquals(View.GONE, setupOverlay.visibility)

        val errorSettingsBtn = activity.findViewById<View>(R.id.btnErrorSettings)
        assertEquals(View.GONE, errorSettingsBtn.visibility)

        val isSecure = (activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
        assertFalse("FLAG_SECURE should be off on non-exam launch screen", isSecure)
    }

    @Test
    fun `persisted violation lock survives restart and enforces FLAG_SECURE`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = ExamPreferences(context)
        prefs.setBaseUrl("https://sparta-exam.smkn3tanjungpandan.com/")
        prefs.setViolationCount(1)
        prefs.setViolationLocked(true, byServer = true)

        val activity = Robolectric.buildActivity(MainActivity::class.java)
            .create()
            .start()
            .resume()
            .get()

        val lockOverlay = activity.findViewById<View>(R.id.violationLockOverlay)
        assertEquals(View.VISIBLE, lockOverlay.visibility)

        val isSecure = (activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
        assertTrue("FLAG_SECURE must be active while session is violation-locked", isSecure)
    }

    @Test
    fun `exam preferences normalizes rf gd query url and uses centralized defaults`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = ExamPreferences(context)

        assertEquals("https://sparta-exam.smkn3tanjungpandan.com/", prefs.getBaseUrl())
        assertEquals("https://sparta-exam.smkn3tanjungpandan.com/", prefs.getStartUrl())
        assertFalse(prefs.shouldShowStudentServerSettings())
        assertEquals("https://sparta-exam.smkn3tanjungpandan.com/", ExamPreferences.normalizeBaseUrl("https://sparta-exam.smkn3tanjungpandan.com/?i=1"))
        assertEquals("http://192.168.1.10/sparta-browser/", ExamPreferences.normalizeBaseUrl("http://192.168.1.10/sparta-browser"))

        assertEquals(1, prefs.getMaxViolations())
        prefs.setMaxViolations(3)
        assertEquals(3, prefs.getMaxViolations())
        prefs.clearViolationState()
        assertEquals(0, prefs.getViolationCount())
        assertFalse(prefs.isViolationLocked())

        assertTrue(prefs.verifyAdminPin("3333"))
        assertFalse(prefs.verifyAdminPin("0000"))
        assertTrue(ExamPreferences.isValidHttpUrl("http://192.168.1.10/sparta-browser/"))
        assertTrue(ExamPreferences.isValidHttpUrl("https://sparta-exam.rf.gd/?i=1"))
        assertFalse(ExamPreferences.isValidHttpUrl("http://[IP_SERVER]/sparta-browser/"))
        assertFalse(ExamPreferences.isValidHttpUrl("javascript:alert(1)"))
    }

    @Test
    fun `exam api client parses remote config and lock unlock json flexibly`() {
        val api = ExamApiClient()

        val remote = api.parseRemoteConfigJson("""{"server_url":"https://sparta-exam.rf.gd/?i=1","max_violations":2}""")!!
        assertEquals("https://sparta-exam.rf.gd/", remote.serverUrl)
        assertEquals(2, remote.maxViolations)

        val serverLocked = api.parseExamStatusJson("""{"status":"locked","violation_count":2}""")!!
        assertTrue(serverLocked.isLocked)
        assertTrue(serverLocked.hasExplicitLockState)
        assertEquals(2, serverLocked.violationCount)

        val serverFlagLocked = api.parseExamStatusJson("""{"data":{"locked":1,"violations":"3"}}""")!!
        assertTrue(serverFlagLocked.isLocked)
        assertTrue(serverFlagLocked.hasExplicitLockState)
        assertEquals(3, serverFlagLocked.violationCount)

        val serverUnlocked = api.parseExamStatusJson("""{"status":"active","locked":false}""")!!
        assertFalse(serverUnlocked.isLocked)
        assertTrue(serverUnlocked.hasExplicitLockState)

        val exited = api.parseExamStatusJson("""{"exit_unlocked":true,"status":"exited"}""")!!
        assertTrue(exited.exitUnlocked)
        assertEquals("exited", exited.status)

        val empty = api.parseExamStatusJson("""{}""")!!
        assertFalse(empty.isLocked)
        assertFalse(empty.hasExplicitLockState)
    }
}
