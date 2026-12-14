package de.adis.ai

import org.junit.Assert.*
import org.junit.Test

class GeneratedMediaTest {
    @Test fun finishedMediaDoesNotOverrideTextModel(){assertEquals("",composerMediaProfile("","Stable Diffusion 1.5",false));assertEquals("Stable Diffusion 1.5",composerMediaProfile("","Stable Diffusion 1.5",true));assertEquals("Zeroscope 576w",composerMediaProfile("/video Wind","Stable Diffusion 1.5",false));assertEquals("",composerMediaProfile("neue Textfrage","Zeroscope 576w",false))}
    @Test fun commandProfilesReflectMediaKind(){assertEquals(MediaCommand("image","Stable Diffusion 1.5","ein Haus"),mediaCommand(" /BILD ein Haus "));assertEquals("Wasser\nmit Ton",mediaCommand("/video Wasser\nmit Ton")!!.prompt);assertNull(mediaCommand("echo /Bild Test"));assertNull(mediaCommand("/videofoo Test"));assertEquals("",mediaCommand("/Bild")!!.prompt)}
    @Test fun mediaNamesNeverBecomePathsOrExecutableContent(){for(name in listOf("../x.png","x..png","a/b.png","a%2f.png","CON.png","NUL.mp4","x.svg","x.png.","https://x/y.png"))assertNull(name,generatedMediaMime(name));assertEquals("image/png",generatedMediaMime("picture.PNG"));assertEquals("video/mp4",generatedMediaMime("clip.mp4"))}
}
