package com.unoone.agent.modelmanager

import com.unoone.agent.core.model.GuiOwlArtifact
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelManifestTest {

    private val loader = ModelManifestLoader()

    private val sample = """
        {
          "manifestVersion": 3,
          "models": [
            {
              "id": "gemma-4-e2b",
              "folder": "brain/gemma-4-e2b",
              "type": "llm",
              "version": "gemma-4-E2B-it-litert-lm-b3ca0d2f076785a8f4b2219ddbd2bdb99954eae1",
              "minRamMb": 8192,
              "backend": "any",
              "defaultLanguage": "en",
              "files": [
                {
                  "name": "gemma-4-E2B-it.litertlm",
                  "url": "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/b3ca0d2f076785a8f4b2219ddbd2bdb99954eae1/gemma-4-E2B-it.litertlm",
                  "sha256": "181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c",
                  "sizeBytes": 2588147712,
                  "archive": false
                }
              ]
            },
            {
              "id": "test-archive-asr",
              "folder": "speech/shared/test-archive-asr",
              "type": "asr",
              "version": "test-archive-asr-v1",
              "minRamMb": 2048,
              "backend": "cpu",
              "defaultLanguage": "multi",
              "files": [
                {
                  "name": "test-archive-asr-v1.tar.bz2",
                  "url": "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/test-archive-asr-v1.tar.bz2",
                  "sha256": "cdcd0559c7c73efed54209a926e321afc914d046c5fdbf3665f00dc78180e5ed",
                  "sizeBytes": 292571207,
                  "archive": true,
                  "extractsTo": "test-archive-asr-v1"
                }
              ]
            },
            {
              "id": "sherpa-tts-en",
              "folder": "speech/languages/en-IN/tts",
              "type": "tts",
              "version": "vits-coqui-en-ljspeech",
              "minRamMb": 512,
              "backend": "cpu",
              "defaultLanguage": "en",
              "files": [
                {
                  "name": "model.onnx",
                  "url": "https://huggingface.co/csukuangfj/vits-coqui-en-ljspeech/resolve/main/model.onnx",
                  "sha256": "3c4468add71e72431dec810545dcb44639b0b1fa117994d72dad0864f95ee9fd",
                  "sizeBytes": 114358757,
                  "archive": false
                },
                {
                  "name": "espeak-ng-data.zip",
                  "url": "",
                  "sha256": "289db3099d0b8d074d00578c277220410b0d89880481338f538c0d1bbdea673d",
                  "sizeBytes": 9014002,
                  "archive": true,
                  "asset": "espeak-ng-data.zip",
                  "extractsTo": "espeak-ng-data"
                }
              ]
            }
          ]
        }
    """.trimIndent()

    @Test
    fun shippedManifestPinsBothPlanningArtifacts() {
        val manifest = loader.parse(java.io.File("src/main/assets/models_manifest.json").readText())
        assertEquals(7, manifest.manifestVersion)
        // Exactly two planning brains ship: Gemma 4 E2B (LiteRT-LM) and GUI-Owl 1.5 4B (LLama.cpp).
        assertEquals(2, manifest.models.count { it.type == ModelType.llm })
        val recognizers = manifest.models.filter { it.type == ModelType.asr }
        assertEquals(setOf("tinyasr-en", "tinyasr-hi"), recognizers.map { it.id }.toSet())
        recognizers.forEach { model ->
            assertTrue(model.files.all { it.asset == "tinyasr/${it.name}" && it.url.isEmpty() })
            assertEquals(2, model.files.size)
            assertTrue(model.files.any { it.name == "silero_vad.onnx" })
            assertEquals(setOf("libunoone_tinyasr.so"), ModelMemoryProfile.profile(model).requiredLibraries)
        }
        val e2b = manifest.find("gemma-4-e2b")!!
        assertEquals("brain/gemma-4-e2b", e2b.folder)
        assertEquals("gemma-4-E2B-it.litertlm", e2b.files.single().name)
        assertEquals(2588147712L, e2b.files.single().sizeBytes)
        assertEquals("181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c", e2b.files.single().sha256)
        assertEquals("https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/b3ca0d2f076785a8f4b2219ddbd2bdb99954eae1/gemma-4-E2B-it.litertlm", e2b.files.single().url)
        val owl = manifest.find(GuiOwlArtifact.MANIFEST_ID)!!
        assertEquals(GuiOwlArtifact.FOLDER, owl.folder)
        assertEquals(ModelBackend.cpu, owl.backend)
        assertEquals(2, owl.files.size)
        assertEquals(GuiOwlArtifact.DECODER, owl.files[0].name)
        assertEquals(GuiOwlArtifact.PROJECTOR, owl.files[1].name)
        listOf("gemma-4-e4b", "qwen3.5-2b-mnn", "lfm2.5-1.2b-instruct-gguf", "lfm2.5-2.6b-text-gguf")
            .forEach { assertNull(manifest.find(it)) }
    }

    @Test
    fun parsesCurrentGemmaAndSpeechModels() {
        val manifest = loader.parse(sample)
        assertEquals(3, manifest.manifestVersion)
        assertEquals(3, manifest.models.size)

        val gemma = manifest.find("gemma-4-e2b")
        assertNotNull(gemma)
        assertEquals(ModelType.llm, gemma!!.type)
        assertEquals(ModelBackend.any, gemma.backend)
        assertEquals("brain/gemma-4-e2b", gemma.folder)
        assertEquals(8192, gemma.minRamMb)
        assertEquals("gemma-4-E2B-it.litertlm", gemma.files.single().name)
        assertEquals(2588147712L, gemma.files.single().sizeBytes)
        assertEquals(
            "181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c",
            gemma.files.single().sha256
        )
        assertTrue(gemma.files.single().url.contains("b3ca0d2f076785a8f4b2219ddbd2bdb99954eae1"))
        assertFalse(gemma.files.single().url.contains("/resolve/main/"))
        // Removed catalog entries must never reappear as parseable models.
        assertNull(manifest.find("gemma-4-e4b"))
        assertEquals(1, manifest.models.count { it.type == ModelType.llm })

        val indic = manifest.find("test-archive-asr")
        assertNotNull(indic)
        assertTrue(indic!!.files.single().archive)
        assertEquals(
            "test-archive-asr-v1",
            indic.files.single().extractsTo
        )

        val englishTts = manifest.find("sherpa-tts-en")
        assertNotNull(englishTts)
        assertEquals("speech/languages/en-IN/tts", englishTts!!.folder)
        assertEquals(2, englishTts.files.size)
        assertEquals("espeak-ng-data.zip", englishTts.files.first { it.asset != null }.asset)
    }

    @Test
    fun findByFolderUsesNormalizedV2Paths() {
        val manifest = loader.parse(sample)
        assertEquals("gemma-4-e2b", manifest.findByFolder("brain/gemma-4-e2b")!!.id)
        assertNull(manifest.findByFolder("brain/gemma-4-e4b"))
        assertEquals("test-archive-asr", manifest.findByFolder("speech/shared/test-archive-asr")!!.id)
        assertEquals("sherpa-tts-en", manifest.findByFolder("speech/languages/en-IN/tts")!!.id)
    }

    @Test
    fun unknownKeysAreIgnoredWithoutChangingKnownFields() {
        val withUnknownField = sample.replace(
            "\"manifestVersion\": 3,",
            "\"manifestVersion\": 3, \"futureMetadata\": { \"ignored\": true },"
        )
        val manifest = loader.parse(withUnknownField)
        assertEquals(3, manifest.manifestVersion)
        assertEquals(3, manifest.models.size)
    }

    @Test
    fun parsesArchiveAndBundledAssetMetadata() {
        val manifest = loader.parse(sample)

        val indicFile = manifest.find("test-archive-asr")!!.files.single()
        assertTrue(indicFile.archive)
        assertEquals(
            "test-archive-asr-v1",
            indicFile.extractsTo
        )
        assertNull(indicFile.asset)
        assertEquals(292571207L, indicFile.sizeBytes)

        val ttsFiles = manifest.find("sherpa-tts-en")!!.files
        val networkModel = ttsFiles.first { it.name == "model.onnx" }
        assertFalse(networkModel.archive)
        assertNull(networkModel.asset)

        val bundledData = ttsFiles.first { it.name == "espeak-ng-data.zip" }
        assertTrue(bundledData.archive)
        assertEquals("espeak-ng-data.zip", bundledData.asset)
        assertEquals("espeak-ng-data", bundledData.extractsTo)
        assertTrue(bundledData.url.isEmpty())
    }

    @Test(expected = IllegalArgumentException::class)
    fun unknownFutureVersionIsRejected() { loader.parse("""{"manifestVersion":99,"models":[]}""") }

    @Test(expected = IllegalArgumentException::class)
    fun duplicateIdsAreRejected() {
        loader.parse(sample.replace("\"test-archive-asr\"", "\"gemma-4-e2b\""))
    }

    @Test fun currentManifestVersionSevenRetainsAllPreviousVersions() {
        assertEquals(7, ModelManifestLoader.CURRENT_MANIFEST_VERSION)
        for (version in 1..7) {
            assertEquals(version, loader.parse("""{"manifestVersion":$version,"models":[]}""").manifestVersion)
        }
    }
}
