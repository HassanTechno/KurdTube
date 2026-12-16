package com.techno.kurdtube.backend.update

import com.techno.kurdtube.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpdateNotesTest {
    @Test
    fun normalizesVersionTags() {
        assertEquals("1.3.7", UpdateNotes.normalizeVersion("v1.3.7"))
        assertEquals("1.3.7", UpdateNotes.normalizeVersion(" V1.3.7 "))
        assertEquals("1.3.7", UpdateNotes.normalizeVersion("1.3.7"))
    }

    @Test
    fun mapsBundledReleaseToLocalizedString() {
        assertEquals(R.string.update_notes_1_3_8, UpdateNotes.descriptionResourceId("v1.3.8"))
        assertEquals(R.string.update_notes_1_3_8, UpdateNotes.descriptionResourceId("1.3.8"))
        assertEquals(R.string.update_notes_1_3_7, UpdateNotes.descriptionResourceId("v1.3.7"))
        assertNull(UpdateNotes.descriptionResourceId("1.3.9"))
    }

    @Test
    fun prefersLocalizedTextAndFallsBackToRemoteText() {
        assertEquals("محلی", UpdateNotes.resolveDescription("محلی", "remote"))
        assertEquals("remote", UpdateNotes.resolveDescription(null, "remote"))
        assertEquals("remote", UpdateNotes.resolveDescription("  ", "remote"))
    }
}
