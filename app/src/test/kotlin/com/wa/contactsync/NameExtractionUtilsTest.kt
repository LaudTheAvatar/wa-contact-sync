package com.wa.contactsync

import com.wa.contactsync.domain.NameExtractionUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NameExtractionUtilsTest {

    @Test
    fun testExtractMyNameIs() {
        val message = "Hello there! My name is John. Can you send the file?"
        val name = NameExtractionUtils.extractName(message)
        assertEquals("John", name)
    }

    @Test
    fun testExtractIAmTwoWords() {
        val message = "Hi! I am Sarah Connor, checking in about the project."
        val name = NameExtractionUtils.extractName(message)
        assertEquals("Sarah Connor", name)
    }

    @Test
    fun testExtractImContraction() {
        val message = "Hey, im David, let's connect tomorrow."
        val name = NameExtractionUtils.extractName(message)
        assertEquals("David", name)
    }

    @Test
    fun testExtractCallMe() {
        val message = "Please call me Michael when you have a moment."
        val name = NameExtractionUtils.extractName(message)
        assertEquals("Michael", name)
    }

    @Test
    fun testBlacklistedWordsAreIgnored() {
        val message = "Hello! My name is WhatsApp Support."
        val name = NameExtractionUtils.extractName(message)
        assertNull(name)
    }

    @Test
    fun testGenericSentencesDoNotExtractName() {
        val message = "Good morning! Are you available for a quick call?"
        val name = NameExtractionUtils.extractName(message)
        assertNull(name)
    }
}
