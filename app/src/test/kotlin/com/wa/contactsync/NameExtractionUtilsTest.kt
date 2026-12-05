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

    @Test
    fun testExtractNameIsTwoWords() {
        // "name is X" pattern
        val message = "Name is Alice Johnson"
        assertEquals("Alice Johnson", NameExtractionUtils.extractName(message))
    }

    @Test
    fun testExtractNameIsOneWord() {
        val message = "Name is Bob"
        assertEquals("Bob", NameExtractionUtils.extractName(message))
    }

    @Test
    fun testRejectsCommonWordsAsNames() {
        // "name is" followed by a common word should not extract
        val message = "name is a test"
        assertNull(NameExtractionUtils.extractName(message))
    }

    @Test
    fun testRejectsMonthAsName() {
        val message = "My name is january"
        assertNull(NameExtractionUtils.extractName(message))
    }

    @Test
    fun testRejectsDayAsName() {
        val message = "This is monday"
        assertNull(NameExtractionUtils.extractName(message))
    }

    @Test
    fun testStandaloneCapitalizedNameInSentenceNotGuessed() {
        // Names are NOT guessed from arbitrary capitalised words inside a
        // sentence: that produced false names from verses/brands in real use.
        // Mid-sentence names must come from a self-introduction (handled above)
        // or from the WhatsApp display name via notification/scanner.
        val message = "Hello John how are you today?"
        assertNull(NameExtractionUtils.extractName(message))
    }

    @Test
    fun testWholeMessageIsAName() {
        // A message consisting of nothing but a title-cased name is trusted.
        val message = "Richard Michael Davis"
        assertEquals("Richard Michael Davis", NameExtractionUtils.extractName(message))
    }

    @Test
    fun testRejectsThreeWordFiller() {
        // Three common words should not be a name
        val message = "Contact a an the"
        assertNull(NameExtractionUtils.extractName(message))
    }

    @Test
    fun testExtractLowercaseIm() {
        // Lowercase self-introductions are title-cased, not rejected.
        assertEquals("Tunde", NameExtractionUtils.extractName("im tunde"))
    }

    @Test
    fun testExtractLowercaseContractionWithEmoji() {
        assertEquals("Sarah", NameExtractionUtils.extractName("i'm sarah \uD83D\uDE0A"))
    }

    @Test
    fun testExtractLowercaseMyNameIs() {
        assertEquals("Kemi", NameExtractionUtils.extractName("my name is kemi"))
    }

    @Test
    fun testExtractLowercaseThisIs() {
        assertEquals("Ade", NameExtractionUtils.extractName("this is ade, from lagos"))
    }

    @Test
    fun testExtractLowercaseCallMe() {
        assertEquals("Zaynab", NameExtractionUtils.extractName("please call me zaynab"))
    }

    @Test
    fun testExtractItsLowercase() {
        assertEquals("Femi", NameExtractionUtils.extractName("its femi here"))
    }

    @Test
    fun testLowercaseFillerStillRejected() {
        assertNull(NameExtractionUtils.extractName("i am interested in the offer"))
        assertNull(NameExtractionUtils.extractName("this is fine"))
    }

    @Test
    fun testSelfIntroOnlyRejectsUiLabels() {
        // Regression: scanner intro search over visible UI labels adopted
        // timestamps/buttons/row titles ("Yesterday", "Back") as contact names.
        // Self-intro extraction must never do standalone guessing.
        assertNull(NameExtractionUtils.extractSelfIntroName("Yesterday"))
        assertNull(NameExtractionUtils.extractSelfIntroName("Back"))
        assertNull(NameExtractionUtils.extractSelfIntroName("Meta Business Agent"))
        assertNull(NameExtractionUtils.extractSelfIntroName("Sarah Connor"))
    }

    @Test
    fun testSelfIntroOnlyExtractsIntros() {
        assertEquals("Tunde", NameExtractionUtils.extractSelfIntroName("im tunde"))
        assertEquals(
            "Sarah",
            NameExtractionUtils.extractSelfIntroName("my name is sarah, nice to meet you")
        )
        assertNull(NameExtractionUtils.extractSelfIntroName("how did you get my number"))
    }
}
