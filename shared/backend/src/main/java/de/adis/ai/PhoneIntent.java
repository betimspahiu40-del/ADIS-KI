package de.adis.ai;
import java.util.*;
import java.util.regex.Pattern;

/** Exact, single app-opening requests. Compound instructions remain with the model. */
final class PhoneIntent {
    private static final Pattern OPEN=Pattern.compile("(?iu)^(?:(?:kannst du|bitte)\\s+)?(?:bitte\\s+)?(?:öffne|oeffne|starte|open|launch)\\s+(?:(?:die|den|das)\\s+)?(?:app\\s+)?(.+?)(?:\\s+(?:mit|über|ueber|via)\\s+(shizuku|termux))?[.!?]*$");
    static Map<String,Object> parse(String text){
        if(text.length()>160||text.contains("\n"))return null;var match=OPEN.matcher(text.strip());if(!match.matches())return null;
        String target=match.group(1).strip();if(target.isBlank()||Pattern.compile("(?iu)\\b(?:und|dann|danach|anschließend|anschliessend|sende|schicke|lösche|loesche)\\b|[;\\r\\n]").matcher(target).find())return null;
        return Json.obj("action","launch","target",target,"via",match.group(2)==null?"app":match.group(2).toLowerCase(Locale.ROOT));
    }
}
