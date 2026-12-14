package de.adis.ai;

import java.util.*;

/** Built-in workflows. Loading one conveys guidance, never execution permission. */
final class AdisSkills {
    private static final Map<String,String> GUIDES=Map.of(
            "android-build","Setze die vereinbarte Hauptfunktion in einem vollständigen Projekt um. Spiele brauchen Spielfeld, Eingabe, laufende Darstellung, Pause, Ende und Neustart. Prüfe den Kernablauf und baue mit android_project_prepare_build. Signaturprüfung und Funktionstest getrennt berichten.",
            "windows-gui","Verwende den freigegebenen Desktop-Workspace und doctor. Baue eine echte GUI mit funktionierenden Aktionen. Mobile Builds nutzen den isolierten Build-Exe.ps1, etwa -Kind winforms oder -Kind python -Gui. Gib nur vorhandene Artefakte zurück.",
            "computer-use","Plugin-Status am Laptop abfragen, bei Bedarf lokale Freigabe anfordern, Quelle mit computer.sources auswählen. Beobachte die freigegebene Oberfläche vor Eingaben und prüfe das Ergebnis. Keine Zugangsdaten oder geschützten Dialoge bedienen.",
            "mcp","Passenden vorhandenen MCP-Server verbinden, tatsächliches Werkzeugschema laden, echte IDs ermitteln und das Ergebnis prüfen. Lokale Freigaben gelten.");

    static void register(ToolRegistry tools){
        tools.add("skills_list","Listet vorhandene eingebaute Arbeitsabläufe.",
                ToolRegistry.schema(),a->Json.obj("skills",GUIDES.keySet().stream().sorted().toList()));
        tools.add("skills_load","Lädt einen vorhandenen Skill für die aktuelle Aufgabe. Danach die tatsächlichen Werkzeuge verwenden.",
                ToolRegistry.schema("name","string"),a->{
                    String name=Json.str(a,"name","");
                    if(!GUIDES.containsKey(name))throw new IllegalArgumentException("Skill nicht vorhanden. skills_list verwenden.");
                    return Json.obj("name",name,"guide",GUIDES.get(name));
                });
    }

    static String guidance(String name){return GUIDES.getOrDefault(name,"");}
}
