package de.adis.ai
import org.junit.Assert.*
import org.junit.Test
class SpeechTextTest {
    @Test fun excludesCodeAndRawUrls(){val result=SpeechText.segments("Hallo **Adis**. ```python\nprint('secret code')\n``` Siehe [Python](https://python.org) und https://example.com/path.").joinToString(" ");assertFalse(result.contains("print("));assertFalse(result.contains("https://"));assertTrue(result.contains("Python"));assertTrue(result.contains("Hallo Adis."))}
    @Test fun longSpeechHasBoundedWordSegments(){val text=(1..300).joinToString(" "){"Wort$it"};val parts=SpeechText.segments(text);assertTrue(parts.size>1);assertTrue(parts.all{it.length<=450});assertEquals(text,parts.joinToString(" "))}
    @Test fun emptySpeechProducesNoPlayback(){assertTrue(SpeechText.segments(" \n ").isEmpty())}
}
