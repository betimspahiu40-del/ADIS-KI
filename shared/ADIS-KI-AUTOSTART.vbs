Option Explicit
Dim shell, fso, root, answer, message, taskFile, taskName, check, code
Set shell = CreateObject("WScript.Shell")
Set fso = CreateObject("Scripting.FileSystemObject")
root = fso.GetParentFolderName(WScript.ScriptFullName)
message = "Sollen Backend, Docker-Container, Windows Sandbox" & vbCrLf & _
          "und Tailscale f" & ChrW(252) & "r deine KI-App gestartet werden?" & vbCrLf & vbCrLf & _
          "Ja: Dienste starten und Ausf" & ChrW(252) & "hrungsumgebungen pr" & ChrW(252) & "fen." & vbCrLf & _
          "Container und Sandbox starten pro KI-Auftrag frisch."
If WScript.Arguments.Count = 1 Then
    If WScript.Arguments(0) = "/test-no" Then
        answer = vbNo
    Else
        WScript.Quit 2
    End If
Else
    answer = MsgBox(message, vbYesNo + vbQuestion + vbDefaultButton2, "ADIS KI - Start nach Anmeldung")
End If
If answer <> vbYes Then
    If WScript.Arguments.Count = 1 Then WScript.Echo "NEIN: Kein Startauftrag ausgeloest."
    WScript.Quit 0
End If
If Not fso.FileExists(root & "\.data\start-stack-task.txt") Then
    MsgBox "Die Starteinrichtung fehlt. Install-Startup.ps1 erneut ausfuehren.", vbExclamation, "ADIS KI"
    WScript.Quit 1
End If
Set taskFile = fso.OpenTextFile(root & "\.data\start-stack-task.txt", 1)
taskName = Trim(taskFile.ReadLine)
taskFile.Close
Set check = New RegExp
check.Pattern = "^ADIS-KI-StartStack-[A-F0-9]{12}$"
If Not check.Test(taskName) Then WScript.Quit 2
code = shell.Run("schtasks.exe /Run /TN """ & taskName & """", 0, True)
If code <> 0 Then MsgBox "Der KI-Start konnte nicht angestossen werden. Bitte die Starteinrichtung pruefen.", vbExclamation, "ADIS KI"
WScript.Quit code
