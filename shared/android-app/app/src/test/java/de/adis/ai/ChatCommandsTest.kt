package de.adis.ai
import org.junit.Assert.*
import org.junit.Test
class ChatCommandsTest {
    @Test fun mediaCommandsPreserveActualRequest(){val text="/BILD Ein Haus\nbei Nacht";assertEquals(text,parseChatCommand(text).text);assertTrue(parseChatCommand(text).notice!!.contains("Stable Diffusion 1.5"));assertTrue(parseChatCommand("/video Wind").notice!!.contains("Zeroscope 576w"))}
    @Test fun emptyGenerationCommandIsNotSubmitted(){assertEquals("",parseChatCommand("/Bild").text);assertEquals("",parseChatCommand("/VIDEO ").text)}
    @Test fun standaloneFastArmsNextRequest(){val result=parseChatCommand("/fast");assertEquals("",result.text);assertEquals("fast",result.mode);assertTrue(result.notice!!.contains("angewendet"))}
    @Test fun fastProjectKeepsActualTask(){val result=parseChatCommand("/fastdai Erstelle\nzwei Dateien");assertEquals("fastdai",result.mode);assertEquals("Erstelle\nzwei Dateien",result.text)}
    @Test fun trailingProjectSpeedIsApplied(){val result=parseChatCommand("Erstelle eine moderne App /fastdai");assertEquals("fastdai",result.mode);assertEquals("Erstelle eine moderne App",result.text);assertTrue(result.notice!!.contains("angewendet"))}
    @Test fun trailingCommandsPreserveSource(){assertEquals("echo /fastdai",parseChatCommand("echo /fastdai").text);assertEquals("```text\n/fastdai",parseChatCommand("```text\n/fastdai").text);assertEquals("echo /fast",parseChatCommand("echo /fast").text)}
    @Test fun caseAndWhitespaceAreConsistent(){assertEquals("Projekt",parseChatCommand("/FASTDAI\tProjekt").text);assertEquals("fast",parseChatCommand("Erkläre das bitte /FAST").mode)}
    @Test fun slashInsideSourceIsPreserved(){assertEquals("/fastly Test",parseChatCommand("/fastly Test").text);assertEquals("echo /fast",parseChatCommand("echo /fast").text)}
    @Test fun normalClearsPendingMode(){assertEquals("normal",parseChatCommand("/normal","fastdai").mode)}
    @Test fun planAndReviewDoNotAuthorizeWrites(){assertTrue(parseChatCommand("/plan App").text.contains("Noch keine Dateien ändern"));assertTrue(parseChatCommand("/review App").text.contains("Noch keine Dateien ändern"))}
}
