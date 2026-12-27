package com.hdemirbassmusic.music.lyrics

import com.hdemirbassmusic.music.lyrics.LyricsUtils.CjkScript
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/**
 * Japanese romanization regressions: kana-only lines used to pass through untransliterated,
 * and kanji-only lines in a Japanese lyric sheet were sent to the pinyin romanizer.
 */
class JapaneseRomanizationTest {
    @Test
    fun romanizesKatakanaOnlyLine() {
        assertEquals("aishiteru", LyricsUtils.katakanaToRomaji("アイシテル"))
    }

    @Test
    fun romanizesHiraganaOnlyLine() {
        // IPADIC reports no reading for unknown words and the surface stays hiragana, so the
        // converter itself has to accept hiragana.
        assertEquals("aishiteru", LyricsUtils.katakanaToRomaji("あいしてる"))
    }

    @Test
    fun romanizesHalfwidthKatakanaLine() {
        assertEquals("aishiteru", LyricsUtils.katakanaToRomaji("ｱｲｼﾃﾙ"))
    }

    @Test
    fun combinesHalfwidthKatakanaVoicedMarks() {
        assertEquals("gakkou", LyricsUtils.katakanaToRomaji("ｶﾞｯｺｳ"))
    }

    @Test
    fun romanizesSokuonAndLoanwordDigraphs() {
        assertEquals("gakkou", LyricsUtils.katakanaToRomaji("ガッコウ"))
        assertEquals("macchi", LyricsUtils.katakanaToRomaji("マッチ"))
        assertEquals("faito", LyricsUtils.katakanaToRomaji("ファイト"))
        assertEquals("vaiorin", LyricsUtils.katakanaToRomaji("ヴァイオリン"))
    }

    @Test
    fun dropsLongVowelMarks() {
        assertEquals("kohi", LyricsUtils.katakanaToRomaji("コーヒー"))
    }

    @Test
    fun leavesLatinAndDigitsUntouched() {
        assertEquals("track 2", LyricsUtils.katakanaToRomaji("track 2"))
    }

    @Test
    fun kanjiOnlyLineInJapaneseSheetIsRomanizedByTheJapaneseTokenizer() = runBlocking {
        val sheet = "君の名前\n東京"
        assertTrue(LyricsUtils.isJapaneseLyrics(sheet))
        assertEquals(CjkScript.JAPANESE, LyricsUtils.cjkScriptFor("東京", japaneseSheet = true))

        val romanized = LyricsUtils.romanizeJapanese("東京")
        assertNotNull("the Japanese tokenizer should romanize a kanji-only line", romanized)
        assertTrue(romanized!!.contains("toukyou"))
        assertFalse("kanji survived romanization: $romanized", romanized.any { it in '\u4E00'..'\u9FFF' })
    }

    @Test
    fun kanjiOnlySheetWithoutKanaStaysChinese() {
        assertEquals(CjkScript.CHINESE, LyricsUtils.cjkScriptFor("夜空中最亮的星", japaneseSheet = false))
        assertEquals(CjkScript.CHINESE, LyricsUtils.cjkScriptFor("東京", japaneseSheet = false))
    }

    @Test
    fun mixedJapaneseAndEnglishLineIsJapanese() {
        assertTrue(LyricsUtils.isJapanese("東京は Tokyo の街"))
        assertEquals(CjkScript.JAPANESE, LyricsUtils.cjkScriptFor("東京は Tokyo の街", japaneseSheet = true))
        // Kanji, one kana, and a long Latin tail: the kana ratio is measured against CJK
        // characters, so the Latin tail cannot push the line into the Chinese branch.
        assertEquals(CjkScript.JAPANESE, LyricsUtils.cjkScriptFor("純情恋物語のstory", japaneseSheet = true))
    }

    @Test
    fun halfwidthKatakanaLineIsDetectedAsJapanese() {
        assertTrue(LyricsUtils.isJapanese("ｱｲｼﾃﾙ"))
        assertTrue(LyricsUtils.isJapaneseLyrics("ｱｲｼﾃﾙ"))
    }

    @Test
    fun nonJapaneseLinesNeedNoJapaneseRomanization() {
        assertFalse(LyricsUtils.isJapanese("Hello world"))
        assertEquals(CjkScript.NONE, LyricsUtils.cjkScriptFor("Hello world", japaneseSheet = false))
        assertEquals(CjkScript.NONE, LyricsUtils.cjkScriptFor("Seni seviyorum", japaneseSheet = false))
        assertEquals(CjkScript.NONE, LyricsUtils.cjkScriptFor("사랑해", japaneseSheet = false))
        assertEquals(CjkScript.NONE, LyricsUtils.cjkScriptFor("사랑해", japaneseSheet = true))
    }

    @Test
    fun lineSplittingDoesNotDefeatSheetDetection() {
        // The parser hands back one entry per line (see TimedLyricsParser.parse), so the kanji-only
        // lines can only be classified from the whole sheet, never on their own.
        val lyrics = """
            [00:01.00]東京の夜
            [00:05.00]君の名前を呼ぶ
            [00:09.00]just a whisper
        """.trimIndent()
        val japaneseSheet = LyricsUtils.isJapaneseLyrics(lyrics)

        val scripts = TimedLyricsParser.parse(lyrics).map { entry ->
            LyricsUtils.cjkScriptFor(entry.text, japaneseSheet)
        }

        assertEquals(
            listOf(CjkScript.JAPANESE, CjkScript.JAPANESE, CjkScript.NONE),
            scripts,
        )
    }

    @Test
    fun turkishLocaleDoesNotBreakRomanization() = runBlocking {
        val default = Locale.getDefault()
        try {
            Locale.setDefault(Locale("tr", "TR"))
            // Pinyin is uppercase; lowercasing it with the device locale turned "NI" into "nı".
            assertEquals("ni", LyricsUtils.romanizeChinese("你"))
            assertEquals("aishiteru", LyricsUtils.katakanaToRomaji("アイシテル"))
            val japanese = LyricsUtils.romanizeJapanese("東京")
            assertNotNull(japanese)
            assertFalse("dotted/dotless i leaked from the Turkish locale: $japanese", japanese!!.contains('ı'))
        } finally {
            Locale.setDefault(default)
        }
    }

    @Test
    fun blankAndSymbolOnlyLinesProduceNoRomanization() = runBlocking {
        assertNull(LyricsUtils.romanizeJapanese(""))
        assertNull(LyricsUtils.romanizeJapanese("   "))
        assertNull(LyricsUtils.romanizeJapanese("〜〜〜"))
    }
}
