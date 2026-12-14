package de.adis.ai

/** Speech uses sentence/word boundaries, without reading source code or long URLs aloud. */
object SpeechText {
    fun segments(value:String):List<String>{
        val clean=value.replace(Regex("```[\\s\\S]*?```")," Der Code steht im Chat. ").replace(Regex("\\[([^]]+)\\]\\(https?://[^)]+\\)"),"$1").replace(Regex("https?://\\S+")," Weblink ").replace(Regex("[*#`_]"),"").replace(Regex("[ \\t]+")," ").trim().take(6000)
        val result=mutableListOf<String>();var current=""
        for(sentence in clean.split(Regex("(?<=[.!?;])\\s+|\\n+"))){
            var remaining=sentence.trim();if(remaining.isBlank())continue
            val limit=if(result.isEmpty())240 else 450
            if(current.isNotEmpty()&&current.length+remaining.length+1<=limit){current+=" $remaining";continue}
            if(current.isNotEmpty()){result+=current;current=""}
            while(remaining.length>(if(result.isEmpty())240 else 450)){
                val cap=if(result.isEmpty())240 else 450
                val space=remaining.lastIndexOf(' ',cap);val end=if(space>=cap/2)space else cap
                result+=remaining.take(end);remaining=remaining.drop(end).trimStart()
            }
            current=remaining
        }
        if(current.isNotBlank())result+=current
        return result
    }
}
