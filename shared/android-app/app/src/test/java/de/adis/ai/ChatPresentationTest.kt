package de.adis.ai

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ChatPresentationTest {
    private val saved=JSONObject().put("systemPrompt","Ursprünglich").put("num_ctx",8192).put("temperature",0.7)

    @Test fun changingContextDoesNotOverwriteTheDesktopPrompt(){
        val patch=answerChanges(saved,"Ursprünglich",0.7f,"16384")!!
        assertEquals(1,patch.length())
        assertEquals(16384,patch.getInt("num_ctx"))
        assertEquals(0,answerChanges(saved,"Ursprünglich",0.7f,"8192")!!.length())
    }

    @Test fun changingPromptDoesNotResetContext(){
        val patch=answerChanges(saved,"Neue Vorgabe",0.7f,"8192")!!
        assertEquals(1,patch.length())
        assertEquals("Neue Vorgabe",patch.getString("systemPrompt"))
        assertFalse(patch.has("num_ctx"))
    }

    @Test fun invalidSettingsAreNotSubmitted(){
        for(size in listOf("0","511","16385","12.5",""))assertNull(answerChanges(saved,"",0.7f,size))
        assertNull(answerChanges(saved,"x".repeat(8001),0.7f,"8192"))
        assertNull(answerChanges(saved,"",Float.NaN,"8192"))
    }

    @Test fun timelineShowsOnlyVerifiedUpdatesAndAllReceipts(){
        val steps=listOf("finished","finished","failed","requested").map{
            JSONObject().put("phase",it).put("note",if(it=="finished")"Gespeichert" else "Unbestätigt")
        }
        val groups=workGroups(steps)
        assertEquals(listOf("Gespeichert",""),groups.map{it.note})
        assertEquals(steps,groups.flatMap{it.steps})
        assertTrue(workGroups(emptyList()).isEmpty())
    }

    @Test fun toolDiagnosticIsReadableWithoutOfferingAnAction() {
        val chat = JSONObject("""{"messages":[{"role":"assistant","content":"Hinweis","approvals":[{"error":"Layout fehlt","recovery":{}}]}]}""")
        val row = chat.chatMessages().single()
        assertTrue(row.approvals.isEmpty())
        assertEquals("failed", row.status)
        assertEquals("Hinweis\n\nLayout fehlt", row.content)
    }

    @Test fun mixedLegacyRowsPreserveEditIndicesAndUsableData() {
        val chat = JSONObject("""{"messages":[null,{"role":"user","id":"dup","imageFiles":[null,"abc"]},
            {"role":"assistant","id":"dup","approvals":[null,{"id":null},{"id":"ok","script":"dir"}],
            "workSteps":[null,{"label":"Prüfen"}],"artifacts":[{},{"name":"out.zip"}]}]}""")
        val rows=chat.chatMessages()
        assertEquals(3, rows.size)
        assertEquals("user", rows[1].role)
        assertEquals(listOf("abc"),rows[1].imageFiles)
        assertEquals("ok",rows[2].approvals.single().getString("id"))
        assertEquals("out.zip",rows[2].artifacts.single().getString("name"))
        assertEquals(1,rows[2].workSteps.size)
        assertEquals(3, rows.withIndex().map { it.chatRowKey() }.distinct().size)
    }
}
