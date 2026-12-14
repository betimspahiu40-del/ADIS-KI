param([switch]$Probe,[string]$WaveFile)
$ErrorActionPreference='Stop'
$utf8=New-Object Text.UTF8Encoding($false)
[Console]::OutputEncoding=$utf8
$OutputEncoding=$utf8
function Emit($Value){[Console]::WriteLine(($Value|ConvertTo-Json -Compress -Depth 4));[Console]::Out.Flush()}
$recognizer=$null
try{
 Add-Type -AssemblyName System.Speech
 $installed=@([System.Speech.Recognition.SpeechRecognitionEngine]::InstalledRecognizers())
 $chosen=$installed|Where-Object {$_.Culture.Name -eq 'de-DE'}|Select-Object -First 1
 if(-not $chosen){throw 'Deutsche Windows-Spracherkennung fehlt. Unter Windows Sprache/Sprachpaket Deutsch installieren.'}
 if($Probe){Emit @{kind='status';ready=$true;culture=$chosen.Culture.Name;engine='Windows System.Speech (lokal)'};exit 0}
 $recognizer=New-Object System.Speech.Recognition.SpeechRecognitionEngine($chosen)
 $recognizer.LoadGrammar((New-Object System.Speech.Recognition.DictationGrammar))
 $recognizer.EndSilenceTimeout=[TimeSpan]::FromMilliseconds(700)
 $recognizer.EndSilenceTimeoutAmbiguous=[TimeSpan]::FromMilliseconds(1000)
 if($WaveFile){
  $recognizer.SetInputToWaveFile([IO.Path]::GetFullPath($WaveFile))
  $result=$recognizer.Recognize([TimeSpan]::FromSeconds(20))
  if(-not $result){throw 'Keine Sprache in der WAV-Testdatei erkannt'}
  Emit @{kind='text';text=$result.Text;confidence=$result.Confidence;source='wave-test'};exit 0
 }
 $recognizer.SetInputToDefaultAudioDevice()
 Register-ObjectEvent -InputObject $recognizer -EventName SpeechRecognized -SourceIdentifier AdisSpeech -Action {
  $result=$Event.SourceEventArgs.Result
  if($result -and $result.Confidence -ge 0.30){[Console]::WriteLine((@{kind='text';text=$result.Text;confidence=$result.Confidence}|ConvertTo-Json -Compress));[Console]::Out.Flush()}
 }|Out-Null
 $recognizer.RecognizeAsync([System.Speech.Recognition.RecognizeMode]::Multiple)
 Emit @{kind='ready';culture=$chosen.Culture.Name}
 $line=[Console]::In.ReadLineAsync()
 while(-not $line.IsCompleted){Start-Sleep -Milliseconds 50}
 $recognizer.RecognizeAsyncCancel()
 Emit @{kind='stopped'}
}catch{Emit @{kind='error';message=$_.Exception.Message};exit 1}
finally{
 Unregister-Event -SourceIdentifier AdisSpeech -ErrorAction SilentlyContinue
 if($recognizer){$recognizer.Dispose()}
}
