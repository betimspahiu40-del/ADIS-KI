package de.adis.ai;

import com.sun.net.httpserver.HttpExchange;
import java.util.*;

/** Request scoped. Never interpolate a raw header or change the shared user prompt. */
final class ClientLanguage {
    private static final String DEFAULT = "Du bist ADIS KI. Antworte hilfreich auf Deutsch.";
    private final Locale locale;
    private ClientLanguage(Locale locale) { this.locale = locale; }
    static ClientLanguage from(HttpExchange exchange) {
        return parse(exchange.getRequestHeaders().getFirst("Accept-Language"));
    }
    static ClientLanguage parse(String header) {
        if(header != null && header.length() <= 512) {
            try {
                for (Locale.LanguageRange range : Locale.LanguageRange.parse(header)) {
                    if(range.getWeight() <= 0 || !range.getRange().matches("[a-z]{2,3}(-[a-z0-9]{2,8}){0,3}")) continue;
                    Locale value = Locale.forLanguageTag(range.getRange()).stripExtensions();
                    String language = value.getDisplayLanguage(Locale.ENGLISH);
                    if(!language.isBlank() && !language.equalsIgnoreCase(value.getLanguage()) && !"und".equals(value.getLanguage()))
                        return new ClientLanguage(value);
                }
            } catch (IllegalArgumentException ignored) { /* compatibility for older clients */ }
        }
        return new ClientLanguage(Locale.GERMAN);
    }
    String prompt(Map<String,Object> settings) {
        String prompt = Json.str(settings,"systemPrompt",DEFAULT);
        if(!"de".equals(locale.getLanguage()) && (prompt.equals(DEFAULT) || prompt.equals("Du bist ADIS KI. Antworte auf Deutsch.")))
            return "You are ADIS KI. Be helpful.";
        return prompt;
    }
    String instruction() {
        String language = locale.getDisplayName(Locale.ENGLISH);
        return "\nDevice language: " + language + " (" + locale.toLanguageTag() + "). Write your replies and progress in " +
                language + " unless the user explicitly asks for a different language. Keep code, tool identifiers, paths and quoted text intact.";
    }
}
