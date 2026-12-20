package com.ling20.translator

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Locale

class LanguageModelsTest {
    @get:Rule val temp = TemporaryFolder()
    private val to = LanguagePack.TO_RU
    private val from = LanguagePack.FROM_RU

    @Test fun singlePickerUsesTheHeaderAndPreservesIt() {
        for ((bytes, kind) in listOf("GGUFdata".toByteArray() to ModelFormat.GGUF,
            byteArrayOf(80, 75, 3, 4, 5) to ModelFormat.ZIP)) {
            val stream = ByteArrayInputStream(bytes).buffered()
            assertEquals(kind, detectFormat(stream))
            assertArrayEquals(bytes, stream.readBytes())
        }
        for (invalid in listOf("G", "GGUE", "plain", "PK00", "")) {
            assertThrows(IllegalArgumentException::class.java) { detectFormat(invalid.byteInputStream().buffered()) }
        }
    }

    @Test fun oldLayoutSurvivesAndReplacingAPackDoesNotAffectTheOther() {
        val root = temp.newFolder("camera-packs-v1")
        val dir = PackStorage(root)
        fun put(folder: File, value: String) {
            assertTrue(folder.mkdirs())
            File(folder, "data").writeText(value)
        }
        put(File(root, "to-RU"), "old")
        put(File(root, "from-RU"), "kept")
        dir.recover()
        dir.replace {
            put(dir.incoming(to), "new")
            setOf(to)
        }
        assertEquals("new", File(root, "to-RU/data").readText())
        dir.remove(to)
        assertFalse(File(root, "to-RU").exists())
        assertEquals("kept", File(root, "from-RU/data").readText())
    }

    @Test fun simultaneousUpdateRollsBackOnFailureOfSecondDirection() {
        val dir = PackStorage(temp.newFolder())
        for (pack in LanguagePack.entries) {
            dir.folder(pack).mkdirs()
            File(dir.folder(pack), "current").writeText(pack.title)
        }
        assertThrows(IllegalStateException::class.java) {
            dir.replace {
                dir.incoming(to).mkdirs()
                File(dir.incoming(to), "new").writeText("v2")
                // A failed second move must restore both previous directories.
                linkedSetOf(to, from)
            }
        }
        for (pack in LanguagePack.entries) {
            assertEquals(pack.title, File(dir.folder(pack), "current").readText())
            assertFalse(File(dir.folder(pack), "new").exists())
        }
    }

    @Test fun interruptedInstallationIsRecoveredAfterRestart() {
        val root = temp.newFolder()
        val stage = File(root, ".staging")
        File(stage, "old-to-RU").mkdirs()
        File(stage, "old-to-RU/lex").writeText("v1")
        File(stage, ".pending").createNewFile()
        File(stage, "new-from-RU").createNewFile()
        File(root, "to-RU").mkdir()
        File(root, "from-RU").mkdir()
        PackStorage(root).recover()
        assertEquals("v1", File(root, "to-RU/lex").readText())
        assertFalse(File(root, "from-RU").exists())
        assertFalse(stage.exists())
    }

    @Test fun cancellationAndValidationFailurePreserveTheOldPack() {
        val dir = PackStorage(temp.newFolder())
        dir.folder(from).mkdirs()
        val marker = File(dir.folder(from), "old").apply { writeText("verified") }
        assertThrows(IllegalArgumentException::class.java) {
            dir.replace {
                dir.incoming(from).mkdirs()
                throw IllegalArgumentException("corrupt")
            }
        }
        assertEquals("verified", marker.readText())
        assertFalse(dir.incoming(from).exists())
        assertThrows(kotlinx.coroutines.CancellationException::class.java) {
            dir.replace {
                dir.incoming(from).mkdirs()
                throw kotlinx.coroutines.CancellationException("stop")
            }
        }
        assertEquals("verified", marker.readText())
    }

    @Test fun noDoubleCountingAndNoPartialPackReadiness() {
        val model = InstalledModel("model", File("unused"), 2_500_000_000L)
        val state = ModelInventory(model, listOf(PackStatus(to, true, 90_000_000, true),
            PackStatus(from, false, 2_000_000, true)), 33_000_000)
        assertEquals(2_625_000_000L, state.totalBytes)
        assertEquals(1, state.installedCount)
        assertTrue(state.has("zh-en"))
        assertTrue(state.has("en-ru"))
        assertFalse(state.has("ru-en"))
        assertFalse(state.has("en-zh"))
        assertEquals("2,63 ГБ", formatBytes(state.totalBytes))
        assertEquals("33,0 МБ", formatBytes(state.copy(model = null, packs = emptyList()).totalBytes))
    }

    @Test fun everyLanguagePairUsesExactlyTheTwoSharedPacksForATwoWayDialog() {
        for (first in Language.entries) for (second in Language.entries) {
            if (first == second) continue
            val routes = cameraRoute(first, second) + cameraRoute(second, first)
            assertEquals(setOf(to, from), routes.map(LanguagePack::forRoute).toSet())
        }
    }

    @Test fun voicesRespectChoiceAndNeverUseNetworkOrUninstalledItems() {
        val base = VoiceOption("local", Locale.US, 200, 200, false, false)
        val options = listOf(
            base.copy(name = "network", needsNetwork = true, quality = 500),
            base.copy(name = "remote", missingFiles = true, quality = 400),
            base.copy(name = "cn", locale = Locale.CHINA), base.copy(name = "uk", locale = Locale.UK),
            base, base.copy(name = "fast", latency = 90),
        ).availableFor(Locale.US)
        assertEquals(listOf("fast", "local", "uk"), options.map { it.name })
        assertEquals("local", options.selectedVoice("local")?.name)
        assertEquals("fast", options.selectedVoice("network")?.name)
        assertNull(options.availableFor(Locale.CHINA).selectedVoice("cn"))
        assertEquals("1,0×", rateLabel(NORMAL_RATE))
        assertEquals("0,5×", rateLabel(MIN_RATE))
        assertEquals("2,0×", rateLabel(MAX_RATE))
    }
}
