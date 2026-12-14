package de.adis.ai

object SandboxRepair {
    fun prompt(error:String,script:String,language:String,inputs:List<String>,diagnosis:String):String =
        "Korrigiere das fehlgeschlagene Build-Skript anhand der echten Fehlerausgabe bis zum Ende. Lies zuerst files_list und die relevanten Dateien. Prüfe Namen und Arbeitsverzeichnis, bevor du vorhandene Dateien als fehlend meldest. Ausgewählte Dateien liegen in C:\\job\\input, das ist das Arbeitsverzeichnis. Erzeuge nötige Projektunterordner explizit und verwende C:\\tools\\Build-Apk.ps1 -Project C:\\job\\input -Output C:\\job\\output\\app.apk. Keinen gradlew.bat aufrufen oder Gradle-Wrapper simulieren. Keine leeren XML-Ressourcen anlegen. Alle referenzierten Klassen, Ressourcen und passenden Builddateien müssen wirklich vorhanden sein. APK-Pfade nicht raten: Der Helfer exportiert die tatsächliche Debug-APK. Bereite danach ein korrigiertes Skript mit den tatsächlich benötigten inputFiles zur Prüfung vor. Keine identische Wiederholung und keine unbelegten Erfolgsmeldungen.\n"+
        "Fehler: ${if(error.length>7000)error.take(1000)+"\n[gekürzt; Fehlerende]\n"+error.takeLast(6000)else error}\nSprache: $language\nBisherige inputFiles: ${inputs.joinToString(", ").ifBlank{"Keine - vor dem neuen Versuch benötigte Eingaben auswählen"}}\nDiagnose: ${diagnosis.take(6000)}\nVorheriges Skript:\n${script.take(12000)}"
}
