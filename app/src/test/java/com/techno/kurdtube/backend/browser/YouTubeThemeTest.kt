package com.techno.kurdtube.backend.browser

import org.junit.Assert.assertEquals
import org.junit.Test

class YouTubeThemeTest {
    @Test
    fun addsThemeFieldToEmptyPreference() {
        assertEquals("f6=80000", YouTubeTheme.merge(null, dark = false))
        assertEquals("f6=400", YouTubeTheme.merge("", dark = true))
    }

    @Test
    fun appendsThemeFieldWithoutReorderingOtherFields() {
        assertEquals(
            "f5=30000&hl=en&gl=US&tz=UTC&f6=400",
            YouTubeTheme.merge("f5=30000&hl=en&gl=US&tz=UTC", dark = true),
        )
    }

    @Test
    fun switchesBetweenDarkAndLight() {
        assertEquals(
            "f6=80000&f5=30000",
            YouTubeTheme.merge("f6=400&f5=30000", dark = false),
        )
        assertEquals(
            "f6=400&f5=30000",
            YouTubeTheme.merge("f6=80000&f5=30000", dark = true),
        )
    }

    @Test
    fun keepsUnrelatedThemeBits() {
        assertEquals(
            "f5=30000&f6=80008&hl=en",
            YouTubeTheme.merge("f5=30000&f6=408&hl=en", dark = false),
        )
        assertEquals(
            "f5=30000&f6=408&hl=en",
            YouTubeTheme.merge("f5=30000&f6=80008&hl=en", dark = true),
        )
    }

    @Test
    fun keepsOtherPreferenceValuesVerbatim() {
        assertEquals(
            "f6=80000&f5=30000&tz=Asia%2FTehran",
            YouTubeTheme.merge("f6=400&f5=30000&tz=Asia%2FTehran", dark = false),
        )
    }

    @Test
    fun doesNotTreatASimilarFieldNameAsTheme() {
        assertEquals(
            "f60=400&f6=80000",
            YouTubeTheme.merge("f60=400", dark = false),
        )
    }

    @Test
    fun replacesInvalidThemeValue() {
        assertEquals(
            "f6=400&hl=en",
            YouTubeTheme.merge("f6=zzz&hl=en", dark = true),
        )
    }

    @Test
    fun mergingIsIdempotent() {
        val once = YouTubeTheme.merge("f6=408&f5=30000&hl=en", dark = true)
        assertEquals(once, YouTubeTheme.merge(once, dark = true))
    }
}
