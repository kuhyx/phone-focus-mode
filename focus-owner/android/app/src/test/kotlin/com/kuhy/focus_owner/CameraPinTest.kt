// Other apps' "take a photo" requests go to the policy's camera (2026-12-23:
// with Pixel Camera off, Android offered them to nobody).

package com.kuhy.focus_owner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraPinTest {
    private class FakeDefaults(
        private val activities: Map<String, String>,
        private val answering: Map<String, String> = emptyMap(),
        private val accepts: Boolean = true,
        private val fallback: Map<String, String> = emptyMap(),
    ) : CameraDefaults {
        val calls = mutableListOf<String>()

        override fun activityFor(packageName: String, action: String): String? =
            (if (packageName == "org.night") fallback else activities)[action]

        override fun answeringPackage(action: String): String? = answering[action]

        override fun clear(packageName: String) {
            calls += "clear $packageName"
        }

        override fun pin(packageName: String, activity: String, action: String): Boolean {
            calls += "pin $packageName/$activity $action"
            return accepts
        }
    }

    private fun policy(extra: String) =
        FocusPolicy.parse(
            """
            {
              "schema_version": 1,
              "home": {"latitude": 52.2297, "longitude": 21.0122, "radius_m": 150.0, "hysteresis_m": 30.0},
              "curfew": null,
              "launcher_package": "com.launcher",
              "allowed_packages": ["com.launcher"],
              "night_allowed_packages": ["com.launcher"],
              "never_disable_prefixes": [],
              "workout_unblock_domains": [],
              "browser_packages": []
              $extra
            }
            """.trimIndent(),
        )

    private val withCamera = policy(""","camera_package": "org.cam"""")
    private val allActions = CAPTURE_ACTIONS.associateWith { "org.cam.Main" }

    @Test
    fun `camera_package is parsed, and missing or empty means none`() {
        assertEquals("org.cam", withCamera.cameraPackage)
        assertEquals(null, policy("").cameraPackage)
        assertEquals(null, policy(""","camera_package": """"").cameraPackage)
    }

    @Test
    fun `photo, lock-screen photo and video requests are pinned to the camera`() {
        val defaults = FakeDefaults(allActions)
        assertEquals(CAPTURE_ACTIONS, pinCamera(withCamera, defaults))
        assertEquals(
            listOf(
                "clear org.cam",
                "pin org.cam/org.cam.Main android.media.action.IMAGE_CAPTURE",
                "pin org.cam/org.cam.Main android.media.action.IMAGE_CAPTURE_SECURE",
                "pin org.cam/org.cam.Main android.media.action.VIDEO_CAPTURE",
            ),
            defaults.calls,
        )
    }

    @Test
    fun `a pin already in force is left alone, so passes do not pile up copies`() {
        val defaults = FakeDefaults(allActions, answering = CAPTURE_ACTIONS.associateWith { "org.cam" })
        assertTrue(pinCamera(withCamera, defaults).isEmpty())
        assertTrue(defaults.calls.isEmpty())
    }

    @Test
    fun `one request answered by another app re-pins them all`() {
        val answering = CAPTURE_ACTIONS.associateWith { "org.cam" } + (CAPTURE_ACTIONS.last() to "com.other")
        val defaults = FakeDefaults(allActions, answering = answering)
        assertEquals(CAPTURE_ACTIONS, pinCamera(withCamera, defaults))
        assertEquals("clear org.cam", defaults.calls.first())
    }

    @Test
    fun `a camera hidden by the curfew or not installed keeps the pin it had`() {
        val defaults = FakeDefaults(emptyMap())
        assertTrue(pinCamera(withCamera, defaults).isEmpty())
        assertTrue(defaults.calls.isEmpty())
    }

    private val withFallback = policy(""","camera_package": "org.cam", "camera_fallback_package": "org.night"""")
    private val nightActions = CAPTURE_ACTIONS.associateWith { "org.night.Main" }

    @Test
    fun `camera_fallback_package is parsed, and missing or empty means none`() {
        assertEquals(listOf("org.cam", "org.night"), withFallback.cameraPackages)
        assertEquals(listOf("org.cam"), withCamera.cameraPackages)
        assertEquals(null, policy(""","camera_fallback_package": """"").cameraFallbackPackage)
    }

    @Test
    fun `a camera hidden by the curfew hands its requests to the fallback`() {
        val defaults = FakeDefaults(emptyMap(), fallback = nightActions)
        assertEquals(CAPTURE_ACTIONS, pinCamera(withFallback, defaults))
        assertEquals(listOf("clear org.cam", "clear org.night"), defaults.calls.take(2))
        assertEquals("pin org.night/org.night.Main ${CAPTURE_ACTIONS.first()}", defaults.calls[2])
    }

    @Test
    fun `the camera gets its requests back from the fallback once it is shown`() {
        val answering = CAPTURE_ACTIONS.associateWith { "org.night" }
        val defaults = FakeDefaults(allActions, answering = answering, fallback = nightActions)
        assertEquals(CAPTURE_ACTIONS, pinCamera(withFallback, defaults))
        assertEquals("pin org.cam/org.cam.Main ${CAPTURE_ACTIONS.first()}", defaults.calls[2])
    }

    @Test
    fun `a fallback pin already in force is left alone`() {
        val answering = CAPTURE_ACTIONS.associateWith { "org.night" }
        val defaults = FakeDefaults(emptyMap(), answering = answering, fallback = nightActions)
        assertTrue(pinCamera(withFallback, defaults).isEmpty())
        assertTrue(defaults.calls.isEmpty())
    }

    @Test
    fun `only the requests the camera can answer are pinned`() {
        val photo = CAPTURE_ACTIONS.first()
        assertEquals(listOf(photo), pinCamera(withCamera, FakeDefaults(mapOf(photo to "org.cam.Main"))))
    }

    @Test
    fun `a refused pin is not reported as done`() {
        assertTrue(pinCamera(withCamera, FakeDefaults(allActions, accepts = false)).isEmpty())
    }

    @Test
    fun `no policy or no camera touches nothing`() {
        for (p in listOf(null, policy(""))) {
            val defaults = FakeDefaults(allActions)
            assertTrue(pinCamera(p, defaults).isEmpty())
            assertTrue(defaults.calls.isEmpty())
        }
    }
}
