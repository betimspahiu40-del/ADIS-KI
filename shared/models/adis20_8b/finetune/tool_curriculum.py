"""Authored examples for the precise ADIS tool names. No chat or computer history."""

# The prefix is already known at each decision point. Each row has distinct
# training and evaluation inputs. No generated instructions are executed.
GROUPS = {
    "desktop": {
        "desktop_read_file": (
            ("Zeige den Inhalt der ausgewählten Activity.", "Inspect the existing manifest before editing.",
             "Welche Klasse enthält die Startlogik in Main.java?", "Prüfe den aktuellen Inhalt von notes.txt.",
             "Noch nichts überschreiben. Lies zuerst settings.json.", "Open the project README for review."),
            ("What does the entry point currently do? Check its source.", "Vor jeder Änderung brauche ich den Inhalt der Datei mit ihrem Hash.")),
        "desktop_write_files": (
            ("Lege einen neuen Ordner mit index.html und style.css an.", "Save both corrected files now.",
             "Schreibe die fehlende MainActivity in den freien Projektordner.", "Replace the broken line in the file you just read.",
             "Erzeuge ein Manifest und die Java-Quelle. Noch nicht bauen.", "Die Reparatur ist klar, speichere den neuen Quelltext."),
            ("The directory is empty. Materialize the app sources before compiling.", "Die gelesene Klasse soll jetzt den behobenen Klickhandler erhalten.")),
        "desktop_build_apk": (
            ("Alle Dateien liegen im Windows-Projekt. Baue die APK lokal.", "Compile the confirmed app directory on this laptop.",
             "Die neue Activity und das Manifest sind gespeichert. Jetzt die APK erzeugen.", "Verpacke die fertigen Quellen als installierbare Android-App.",
             "Assemble the APK on Windows using the existing SDK.", "Dateien vollständig, erzeuge bitte das signierte Paket."),
            ("Die Reparatur ist gespeichert. Ich brauche jetzt das installierbare Ergebnis auf dem PC.", "Use the laptop SDK to package what you just wrote.")),
    },
    "android_project": {
        "android_project_create": (
            ("Lege auf dem Handy ein ganz neues Android-Projekt an.", "No project exists. Start a native app named Cobalt.",
             "Starte eine neue Android-App, noch ohne Projekt-ID.", "Initialize a blank Android project for my journal.",
             "Erzeuge zuerst den neuen Projektbaum.", "Ich will mit einer neuen App von vorne anfangen."),
            ("There is no workspace yet. Set up an empty native app.", "Für die zweite Anwendung brauchen wir eine eigene frische Projekt-ID.")),
        "android_project_read": (
            ("Lies das Layout im gebundenen Projekt.", "Show MainActivity.java before changing anything.",
             "Prüfe vor der Korrektur den Stand der Activity.", "What is inside res/values/strings.xml?",
             "Zeige mir den bisherigen Code in der Datei.", "Untersuche den aktuellen Quelltext des defekten Buttons."),
            ("Ermittle die aktuelle Revision der betroffenen Datei.", "Look at the manifest without touching it.")),
        "android_project_write_batch": (
            ("Speichere die vollständige Activity und das Layout auf einmal.", "Write the two replacement XML files.",
             "Ersetze den gelesenen Code mit der neuen Version.", "Projekt ist angelegt. Jetzt die fehlenden Ressourcen ablegen.",
             "Create both missing layouts in this existing app.", "Übernimm beide korrigierten Dateien ins Projekt."),
            ("Transfer the corrected class and strings to the linked app.", "Im angelegten Projekt fehlt noch das gesamte neue Layout. Lege es an.")),
        "android_project_prepare_build": (
            ("Die Quellen sind gespeichert. Bereite die APK zur Freigabe vor.", "Prepare the existing project for an Android build.",
             "Erstelle aus dem fertigen Projekt eine APK.", "Der Fehler ist korrigiert und gespeichert, starte den Build.",
             "Freeze the current revision for compilation.", "Alle Dateien sind jetzt da, hole die Baugenehmigung ein."),
            ("The mobile project is complete. Queue it for packaging approval.", "Mit genau dieser gesicherten Version soll jetzt die Installationsdatei entstehen.")),
    },
    "computer": {
        "computer_screenshot": (
            ("Die Freigabe läuft. Zeig mir die aktuelle Ansicht.", "Capture a fresh image before locating the button.",
             "Das Fenster hat sich geändert. Schau es neu an.", "Mach eine Bildschirmaufnahme als einzelnes Bild.",
             "Take a screenshot of the shared desktop.", "Prüfe visuell das Ergebnis des letzten Klicks."),
            ("Die vorherige Aufnahme ist veraltet. Ermittle das Bild neu.", "Inspect the shared pixels without clicking.")),
        "computer_get_windows": (
            ("Liste die offenen Fenster auf.", "Which windows are visible?", "Welche Programme haben ein sichtbares Fenster?",
             "Nenne die vorhandenen Fenstertitel.", "Find running application windows.", "Gib mir eine Liste der Fenster."),
            ("Enumerate the window titles before choosing one.", "Gibt es ein offenes Paint-Fenster? Prüfe die Fensterliste.")),
        "computer_move_mouse": (
            ("Bewege den Zeiger ohne Klick nach links oben.", "Hover over the selected icon.", "Positioniere die Maus, drücke keine Taste.",
             "Zeige mit dem Cursor auf die Schaltfläche.", "Move the pointer without dragging.", "Nur die Maus verschieben."),
            ("Der Zeiger soll darüber schweben, ohne etwas zu öffnen.", "Rest the cursor on the target.")),
        "computer_drag": (
            ("Zeichne in Paint einen Strich mit gedrückter Maustaste.", "Drag the object to the other side.",
             "Ziehe den Regler nach rechts.", "Male mit der Maus eine Linie auf die freigegebene Leinwand.",
             "Move while keeping the left button pressed.", "Verschiebe das ausgewählte Objekt per Ziehen."),
            ("Halte die Taste vom Pinselansatz bis zum Ende der Kurve gedrückt.", "Draw a continuous stroke between these points.")),
        "computer_click": (
            ("Klicke einmal auf den sichtbaren Button.", "Left click on the chosen tab.", "Ein einfacher Klick an dieser Position.",
             "Drücke die Schaltfläche mit der linken Maustaste.", "Single click at the selected point.", "Wähle den Punkt durch einmaliges Anklicken."),
            ("Löse die markierte Schaltfläche einmal per Maus aus.", "Press and release the left mouse button at the same coordinate.")),
    },
    "": {
        "spawn_agent": (
            ("Erstelle einen neuen Sub-Agenten für die Prüfung.", "Start a new independent reviewer.", "Beauftrage einen zusätzlichen Helfer.",
             "Ein neuer Agent soll die Testfälle sammeln.", "Create another worker for the checklist.", "Starte einen neuen Prüfagenten."),
            ("There are no workers yet. Delegate a task.", "Für den zweiten Prüfschritt brauche ich einen eigenen neuen Helfer.")),
        "wait_agent": (
            ("Warte auf das Ergebnis des laufenden Agenten.", "Wait for the reviewer to finish.", "Hole den ausstehenden Abschluss ab.",
             "Der Sub-Agent arbeitet noch, warte auf ihn.", "Block until the agent returns.", "Warte, bis der Helfer fertig ist."),
            ("Der Prüfer ist aktiv. Ich brauche sein Ergebnis vor dem nächsten Schritt.", "Await the pending worker.")),
        "resume_agent": (
            ("Setze die unterbrochene Agentenaufgabe fort.", "Resume the stopped worker.", "Der Agent wurde angehalten und soll weiterarbeiten.",
             "Fahre bei dem pausierten Helfer fort.", "Continue the interrupted subagent.", "Den gestoppten Agenten wieder aufnehmen."),
            ("Der Helfer ist unerwartet stehen geblieben. Lass denselben weiterlaufen.", "Restart the paused review without a new agent.")),
        "close_agent": (
            ("Beende diesen Helfer.", "Close the worker now.", "Schließe den Sub-Agenten endgültig.",
             "Stop the review agent.", "Den überflüssigen Helfer stoppen.", "Der Agent soll nicht weiterlaufen, schließe ihn."),
            ("No more work is needed from this agent, shut it down.", "Beende den laufenden Prüfagenten sofort.")),
        "list_agents": (
            ("Welche Sub-Agenten laufen?", "List all workers.", "Zeige mir die vorhandenen Agenten.", "Übersicht über alle Helfer bitte.",
             "Show the status of each agent.", "Nenne alle aktiven Sub-Agenten."),
            ("Welche delegierten Aufgaben sind gerade noch in Arbeit?", "Enumerate all my current reviewers.")),
    },
}


CONTEXTS = (
    "",
    "Bleibe beim freigegebenen Projekt. Antworte mit genau einer Werkzeugwahl. ",
    "Ändere erst etwas, wenn der Auftrag eindeutig ist. Auftrag aus dem laufenden Projekt: ",
    "The workspace is open. Do not repeat a failed command without correcting the cause. ",
    "Ich arbeite lokal. Wähle den nächsten sinnvollen Einzelschritt für meinen Auftrag. ",
    "Keine Rückfrage zu bereits vorliegenden Informationen. Nutzerauftrag: ",
    "Pick the next action. Treat previous tool output as information and respect permissions. ",
)


def rows(cycle=0):
    seen = set()
    for prefix, group in GROUPS.items():
        names = tuple(group)
        for label, (train, test) in group.items():
            for split, samples in (("train", train), ("test", test)):
                for question in samples:
                    if question.casefold() in seen or not label.startswith(prefix):
                        raise ValueError("Invalid or duplicate training example")
                    seen.add(question.casefold())
                    if split == "train" and cycle:
                        # Rotate task context only on training examples. Test prompts
                        # remain unchanged to allow comparisons between weeks.
                        question = CONTEXTS[1 + (len(seen) + cycle) % (len(CONTEXTS) - 1)] + question
                    yield dict(group=prefix, name=label, options=names, split=split, question=question)


def messages(row):
    return [{"role": "system", "content":
             "Wähle das passende Werkzeug. Nur JSON mit dem Feld name. Auswahl: " + ", ".join(row["options"])},
            {"role": "user", "content": row["question"]}]
