package fr.arichard.lastlauncher

import fr.arichard.lastlauncher.apps.AppFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppFilterTest {

    @Test
    fun mapsComponentInfoEntriesAndFallsBackToPackage() {
        val parsed = AppFilter.parse(
            """
            <resources>
              <item component="ComponentInfo{com.android.chrome/com.google.android.apps.chrome.Main}" drawable="chrome"/>
              <item component="ComponentInfo{com.example.app}" drawable="example"/>
            </resources>
            """.trimIndent()
        )
        assertEquals(
            "chrome",
            parsed.drawableName("com.android.chrome", "com.google.android.apps.chrome.Main", 1),
        )
        assertEquals("example", parsed.drawableName("com.example.app", "com.example.app.Other", 1))
        assertNull(parsed.drawableName("com.missing", "Main", 1))
    }

    @Test
    fun calendarPrefixWinsOverAStaticMapping() {
        val parsed = AppFilter.parse(
            """
            <resources>
              <calendar component="ComponentInfo{com.google.android.calendar/com.android.calendar.LaunchActivity}" prefix="calendar_"/>
              <item component="ComponentInfo{com.google.android.calendar/com.android.calendar.LaunchActivity}" drawable="calendar_static"/>
            </resources>
            """.trimIndent()
        )
        assertEquals(
            "calendar_9",
            parsed.drawableName(
                "com.google.android.calendar",
                "com.android.calendar.LaunchActivity",
                9,
            ),
        )
        assertEquals(listOf("calendar_9", "calendar_09"), AppFilter.calendarDrawableNames("calendar_", 9))
        assertEquals(listOf("calendar_19"), AppFilter.calendarDrawableNames("calendar_", 19))
    }

    @Test
    fun readsBacksMaskUponAndScale() {
        val parsed = AppFilter.parse(
            """
            <resources>
              <!-- theme extras -->
              <iconback img2="back_b" img1="back_a"/>
              <iconmask img1="mask"/>
              <iconupon img1="upon"/>
              <scale factor="0.7"/>
            </resources>
            """.trimIndent()
        )
        assertEquals(listOf("back_a", "back_b"), parsed.iconBacks)
        assertEquals("mask", parsed.iconMask)
        assertEquals("upon", parsed.iconUpon)
        assertEquals(0.7f, parsed.scale)
        assertTrue(parsed.hasComposition)
    }

    @Test
    fun expandsRelativeActivityNamesAndIgnoresBrokenScale() {
        val parsed = AppFilter.parse(
            """
            <resources>
              <item component="ComponentInfo{com.foo/.Main}" drawable="foo"/>
              <scale factor="nope"/>
            </resources>
            """.trimIndent()
        )
        assertEquals("foo", parsed.drawableName("com.foo", "com.foo.Main", 1))
        assertEquals(1f, parsed.scale)
        assertFalse(parsed.hasComposition)
    }

    @Test
    fun parseComponentAcceptsBareAndBracedForms() {
        assertEquals("a.b" to "a.b.C", AppFilter.parseComponent("a.b/a.b.C"))
        assertEquals("a.b" to "a.b.C", AppFilter.parseComponent("{a.b/a.b.C}"))
        assertEquals("a.b" to null, AppFilter.parseComponent("ComponentInfo{a.b}"))
    }
}
