package com.wa.contactsync

import com.wa.contactsync.domain.NameExtractionUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NameExtractionUtilsTest {

    @Test
    fun testExtractMyNameIs() {
        val message = "Hello there! My name is John. Can you send the file?"
        assertEquals("John", NameExtractionUtils.extractName(message))
    }

    @Test
    fun testExtractIAmTwoWords() {
        val message = "Hi! I am Sarah Connor, checking in about the project."
        assertEquals("Sarah Connor", NameExtractionUtils.extractName(message))
    }

    @Test
    fun testExtractImContraction() {
        val message = "Hey, im David, let's connect tomorrow."
        assertEquals("David", NameExtractionUtils.extractName(message))
    }

    @Test
    fun testExtractCallMe() {
        val message = "Please call me Michael when you have a moment."
        assertEquals("Michael", NameExtractionUtils.extractName(message))
    }

    @Test
    fun testExtractYouCanCallMeThreeWords() {
        val message = "You can call me Mary Jane Watson if you prefer."
        assertEquals("Mary Jane Watson", NameExtractionUtils.extractName(message))
    }

    @Test
    fun testStopsBeforeLowercaseConnector() {
        val message = "This is John from Acme, how can I help?"
        assertEquals("John", NameExtractionUtils.extractName(message))
    }

    @Test
    fun testBlacklistedWordsAreIgnored() {
        val message = "Hello! My name is WhatsApp Support."
        assertNull(NameExtractionUtils.extractName(message))
    }

    @Test
    fun testGenericSentencesDoNotExtractName() {
        val message = "Good morning! Are you available for a quick call?"
        assertNull(NameExtractionUtils.extractName(message))
    }

    @Test
    fun testLowercaseCandidateIsRejected() {
        val message = "I am interested in the offer."
        assertNull(NameExtractionUtils.extractName(message))
    }
}
