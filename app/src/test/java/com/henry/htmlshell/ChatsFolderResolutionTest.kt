package com.henry.htmlshell

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Chunk 1 gate: "chats" must be a legal two-segment parent, exactly like
 * microapps/ and codehistory/, and nothing else may change.
 *
 * HtmlShellSaver.sanitizeFolder() is pure (no Context, no MediaStore), so it is
 * testable on the host JVM.
 */
class ChatsFolderResolutionTest {

    @Test
    fun chats_parent_is_accepted_as_two_segments() {
        assertEquals("chats/chatbox-lite-123", HtmlShellSaver.sanitizeFolder("chats/chatbox-lite-123"))
    }

    @Test
    fun chats_parent_lowercases_like_the_other_nested_parents() {
        // sanitizeFolder lowercases the parent for nested parents; match that convention.
        assertEquals("chats/foo", HtmlShellSaver.sanitizeFolder("CHATS/foo"))
    }

    @Test
    fun chats_without_a_usable_child_falls_back_to_drafts() {
        // "chats/", "chats/." and "chats/.." have no usable second segment.
        assertEquals(HtmlShellSaver.DRAFTS_FOLDER, HtmlShellSaver.sanitizeFolder("chats/"))
        assertEquals(HtmlShellSaver.DRAFTS_FOLDER, HtmlShellSaver.sanitizeFolder("chats/."))
        assertEquals(HtmlShellSaver.DRAFTS_FOLDER, HtmlShellSaver.sanitizeFolder("chats/.."))
    }

    @Test
    fun chats_does_not_gain_a_third_level() {
        // Three segments must collapse to the single-segment rules, never to chats/a/b.
        val out = HtmlShellSaver.sanitizeFolder("chats/a/b.json")
        assertEquals(true, out.none { it == '/' })
    }

    @Test
    fun existing_nested_parents_still_work() {
        assertEquals("microapps/foo", HtmlShellSaver.sanitizeFolder("microapps/foo"))
        assertEquals("codehistory/Bar_abc", HtmlShellSaver.sanitizeFolder("codehistory/Bar_abc"))
    }

    @Test
    fun single_segment_folders_are_unchanged() {
        assertEquals(HtmlShellSaver.MEDIA_FOLDER, HtmlShellSaver.sanitizeFolder("media"))
        assertEquals(HtmlShellSaver.DRAFTS_FOLDER, HtmlShellSaver.sanitizeFolder("Drafts"))
        assertEquals(HtmlShellSaver.DRAFTS_FOLDER, HtmlShellSaver.sanitizeFolder(""))
        assertEquals(HtmlShellSaver.DRAFTS_FOLDER, HtmlShellSaver.sanitizeFolder(null))
        // Legacy lowercase drafts still normalizes to Drafts.
        assertEquals(HtmlShellSaver.DRAFTS_FOLDER, HtmlShellSaver.sanitizeFolder("drafts"))
    }

    @Test
    fun unknown_parent_still_collapses_to_one_segment() {
        // Only the known parents get a slash.
        val out = HtmlShellSaver.sanitizeFolder("notaparent/child")
        assertEquals(true, out.none { it == '/' })
    }
}
