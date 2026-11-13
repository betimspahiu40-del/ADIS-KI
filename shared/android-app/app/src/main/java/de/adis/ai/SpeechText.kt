package de.adis.ai

/** Speech uses sentence/word boundaries, without reading source code or long URLs aloud. */
object SpeechText {
    fun segments(value:String):List<String>{
        val clean=value.replace(Regex("```[\\s\\S]*?```")," Der Code steht im Chat. ").replace(Regex("\\[([^]]+)\\]\\(https?://[^)]+\\)"),"$1").replace(Regex("https?://\\S+")," Weblink ").replace(Regex("[*#`_]"),"").replace(Regex("[ \\t]+")," ").trim().take(6000)
        val result=mutableListOf<String>();var current=""
        for(sentence in clean.split(Regex("(?<=[.!?;])\\s+|\\n+"))){
            var remaining=sentence.trim();if(remaining.isBlank())continue
            if(current.isNotEmpty()&&current.length+remaining.length+1<=450){current+=" $remaining";continue}
            if(current.isNotEmpty()){result+=current;current=""}
            while(remaining.length>450){val space=remaining.lastIndexOf(' ',450);val end=if(space>=220)space else 450;result+=remaining.take(end);remaining=remaining.drop(end).trimStart()}
            current=remaining
        }
        if(current.isNotBlank())result+=current
        return result
    }
}
