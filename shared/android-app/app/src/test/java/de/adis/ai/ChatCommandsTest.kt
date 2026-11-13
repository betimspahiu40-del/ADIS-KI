package de.adis.ai
import org.junit.Assert.*
import org.junit.Test
class ChatCommandsTest {
    @Test fun standaloneFastArmsNextRequest(){val result=parseChatCommand("/fast");assertEquals("",result.text);assertEquals("fast",result.mode);assertTrue(result.notice!!.contains("angewendet"))}
    @Test fun fastProjectKeepsActualTask(){val result=parseChatCommand("/fastdai Erstelle\nzwei Dateien");assertEquals("fastdai",result.mode);assertEquals("Erstelle\nzwei Dateien",result.text)}
    @Test fun slashInsideSourceIsPreserved(){assertEquals("/fastly Test",parseChatCommand("/fastly Test").text);assertEquals("echo /fast",parseChatCommand("echo /fast").text)}
    @Test fun normalClearsPendingMode(){assertEquals("normal",parseChatCommand("/normal","fastdai").mode)}
    @Test fun planAndReviewDoNotAuthorizeWrites(){assertTrue(parseChatCommand("/plan App").text.contains("Noch keine Dateien ändern"));assertTrue(parseChatCommand("/review App").text.contains("Noch keine Dateien ändern"))}
}
