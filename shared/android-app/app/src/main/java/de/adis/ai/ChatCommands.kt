package de.adis.ai

data class ChatCommand(val text:String,val mode:String,val notice:String?=null)
fun parseChatCommand(input:String,pending:String="normal"):ChatCommand {
    val match=Regex("^/(fastdai|fast|normal|help|plan|review|status)(?:\\s+([\\s\\S]*))?$").matchEntire(input.trim())?:return ChatCommand(input,pending)
    val command=match.groupValues[1];val rest=match.groupValues[2]
    return when(command){
        "fast","fastdai","normal"->ChatCommand(rest,command,if(command=="normal")"Standard angewendet" else "${if(command=="fast")"Schnellmodus" else "Schnellprojektmodus"} angewendet · nur nächster Auftrag")
        "help"->ChatCommand("",pending,"/fast · nächste Antwort; /fastdai · nächster Projektauftrag; /normal; /plan <Aufgabe>; /review <Aufgabe>; /status")
        "status"->ChatCommand("",pending,"Verbindungsstatus steht oben im Chat")
        "plan"->ChatCommand("Erstelle einen vollständigen Projektplan. Noch keine Dateien ändern. Aufgabe: $rest",pending)
        else->ChatCommand("Prüfe echte Projektdateien und Tests. Noch keine Dateien ändern. Auftrag: $rest",pending)
    }
}
