plugins { java; application }
java { toolchain { languageVersion.set(JavaLanguageVersion.of(17)) } }
application { mainClass.set("de.adis.ai.Main") }
tasks.withType<JavaCompile>().configureEach { options.encoding = "UTF-8"; options.release.set(17) }
tasks.jar { manifest { attributes["Main-Class"] = "de.adis.ai.Main" }; archiveFileName.set("adis-backend.jar") }
val verifyCore by tasks.registering(JavaExec::class) {
    dependsOn(tasks.testClasses)
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("de.adis.ai.CoreTests")
}
tasks.check { dependsOn(verifyCore) }
