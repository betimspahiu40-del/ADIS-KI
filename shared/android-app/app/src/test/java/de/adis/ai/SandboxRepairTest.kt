package de.adis.ai
import org.junit.Assert.*
import org.junit.Test
class SandboxRepairTest {
 @Test fun repairRetainsInputsAndActualFailure(){
  val prompt=SandboxRepair.prompt("Datei build.gradle.kts fehlt","Get-Content build.gradle.kts","powershell",listOf("build.gradle.kts","gradle.properties"),"working-directory")
  assertTrue(prompt.contains("build.gradle.kts, gradle.properties"));assertTrue(prompt.contains("C:\\job\\input"));assertTrue(prompt.contains("Get-Content build.gradle.kts"));assertTrue(prompt.contains("Keine identische Wiederholung"))
 }
 @Test fun emptyInputSelectionIsNotPresentedAsExistingSandboxFiles(){
  val prompt=SandboxRepair.prompt("missing","exit 1","cmd",emptyList(),"")
  assertTrue(prompt.contains("Keine - vor dem neuen Versuch"));assertTrue(prompt.contains("files_list"));assertTrue(prompt.contains("inputFiles"))
 }
 @Test fun actualErrorAtEndSurvivesLongBuildLogs(){val prompt=SandboxRepair.prompt("start\n"+"progress\n".repeat(2000)+"ACTUAL_FAILURE gradlew.bat","script","powershell",emptyList(),"");assertTrue(prompt.contains("ACTUAL_FAILURE"));assertTrue(prompt.contains("Keine leeren XML"));assertTrue(prompt.contains("Build-Apk.ps1 -Project"))}
}
