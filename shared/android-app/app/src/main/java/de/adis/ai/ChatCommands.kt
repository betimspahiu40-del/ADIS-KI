package de.adis.ai

data class ChatCommand(val text:String,val mode:String,val notice:String?=null)
fun parseChatCommand(input:String,pending:String="normal"):ChatCommand {
    val generation=mediaCommand(input)
    if(generation!=null)return ChatCommand(if(generation.prompt.isBlank())"" else input,pending,if(generation.prompt.isBlank())"Nach /${if(generation.kind=="image")"Bild" else "video"} eine Beschreibung eingeben" else "${generation.profile} · Auftrag wird vorbereitet")
    val prefix=Regex("^/(fastdai|fast|normal|help|plan|review|status)(?:\\s+([\\s\\S]*))?$",RegexOption.IGNORE_CASE).matchEntire(input.trim())
    val suffix=Regex("^([\\s\\S]*\\S)\\s+/(fastdai|fast|normal)\\s*$",RegexOption.IGNORE_CASE).matchEntire(input.trim())
    val natural=suffix!=null&&!suffix.groupValues[1].contains('`')&&!Regex("^(?:[$>{}]|(?:echo|printf|print|code|write-host|write-output|curl|python|node|powershell|pwsh|cmd|gradle|const|let|var|return|import|from|function|def|class|set|call|rem)\\b)",RegexOption.IGNORE_CASE).containsMatchIn(suffix.groupValues[1].trimStart())
    if(prefix==null&&!natural)return ChatCommand(input,pending)
    val command=(prefix?.groupValues?.get(1)?:suffix!!.groupValues[2]).lowercase();val rest=prefix?.groupValues?.get(2)?:suffix!!.groupValues[1]
    return when(command){
        "fast","fastdai","normal"->ChatCommand(rest,command,if(command=="normal")"Standard angewendet" else "${if(command=="fast")"Schnellmodus" else "Schnellprojektmodus"} angewendet · nur nächster Auftrag")
        "help"->ChatCommand("",pending,"/fast · nächste Antwort; /fastdai · nächster Projektauftrag; /normal; /Bild <Beschreibung>; /video <Beschreibung>; /plan <Aufgabe>; /review <Aufgabe>; /status")
        "status"->ChatCommand("",pending,"Verbindungsstatus steht oben im Chat")
        "plan"->ChatCommand("Erstelle einen vollständigen Projektplan. Noch keine Dateien ändern. Aufgabe: $rest",pending)
        else->ChatCommand("Prüfe echte Projektdateien und Tests. Noch keine Dateien ändern. Auftrag: $rest",pending)
    }
}
