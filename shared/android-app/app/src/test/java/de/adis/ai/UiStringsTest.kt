package de.adis.ai

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class UiStringsTest {
    private val values = mapOf("en.json" to """{"Menü":"Menu","Speicher":"Storage","Chat":"Chat"}""",
        "fr.json" to """{"Menu":"Accueil"}""")
    private fun dictionary(code: String) = UiStrings(Locale.forLanguageTag(code)) { values.getValue(it) }
    @Test fun followsSystemLanguageAndKeepsFallback() {
        assertEquals("Menü",dictionary("de-AT")["Menü"])
        assertEquals("Menu",dictionary("en-US")["Menü"])
        assertEquals(" Accueil ",dictionary("fr-FR")[" Menü "])
        assertEquals("Storage",dictionary("fr-CA")["Speicher"])
        assertEquals("Storage",dictionary("zz-ZZ")["Speicher"])
        assertEquals("Menü und Chat",dictionary("fr")["Menü und Chat"])
    }
    @Test fun malformedPacksCannotBreakLaunch() {
        assertEquals("Menü",UiStrings(Locale.CANADA) { "[???]" }["Menü"])
    }
}
