package de.dasdarki.atoll.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordsTest {
    @Test
    fun aRecordIsWrittenLikeOnTheDesktop() {
        assertEquals(
            """{"kind":"workspace","data":{"name":"Arbeit","order":"V"}}""",
            Record.Workspace("Arbeit", "V").toJson(),
        )
    }

    @Test
    fun everyKindSurvivesARoundTrip() {
        val records = listOf(
            Record.Workspace("Arbeit", "V"),
            Record.Island("w", "Doku", 3, true, "a", null),
            Record.Tab("i", "https://example.org/", null, false, "b", 5, 7),
            Record.ArchivedWorkspace(null, "Alt", 2),
            Record.ArchivedIsland("aw", "i", "Insel", 1, 0),
            Record.ArchivedTab("ai", "https://example.org/", "Titel", true, 4, null, 1, 9, true),
        )
        records.forEach { assertEquals(it, Record.fromJson(it.toJson())) }
    }

    @Test
    fun aTabFromTheDesktopIsRead() {
        val json = """{"kind":"tab","data":{"island":"i","url":"u","title":null,"pinned":false,"order":"V","last_used_at":null,"created_at":3}}"""
        val tab = Record.fromJson(json) as Record.Tab
        assertEquals("u", tab.url)
        assertTrue(tab.title == null && tab.lastUsedAt == null)
    }
}
