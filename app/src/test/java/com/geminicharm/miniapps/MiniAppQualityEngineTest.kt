package com.geminicharm.miniapps

import com.geminicharm.model.LunaMiniApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MiniAppQualityEngineTest {

    @Test
    fun builtInKarutaSongCameraPassesFunctionalValidationAndExtractsInsight() {
        val result = MiniAppQualityEngine.validateMiniApp(
            html = BuiltInMiniApps.KARUTA_SONG_CAMERA.htmlCode,
            declaredUsesCamera = BuiltInMiniApps.KARUTA_SONG_CAMERA.usesCamera
        )
        assertTrue("Expected built-in Karuta mini-app to pass validation: ${result.issues}", result.valid)
        assertTrue(result.effectiveUsesCamera)
        assertTrue(result.capabilities.contains("camera_vision"))
        assertTrue(result.capabilities.contains("melody_audio"))
        assertTrue(result.capabilities.contains("speech_tts"))
        assertTrue(result.capabilities.contains("persistent_storage"))
        assertTrue(result.capabilities.contains("haptics"))
        assertTrue(result.controlLabels.contains("Scan Card Now"))
        assertTrue(result.controlLabels.contains("Try Demo Card"))
    }

    @Test
    fun rejectsExternalCdnScriptsStylesheetsAndForbiddenApis() {
        val cdnHtml = """
            <!DOCTYPE html><html><head>
            <script src="https://cdn.tailwindcss.com"></script>
            <link rel="stylesheet" href="https://fonts.googleapis.com/css2?family=Inter">
            </head><body>
            <button onclick="go()">Go</button>
            <script>function go() { fetch("https://example.com"); }</script>
            </body></html>
        """.trimIndent()
        val res = MiniAppQualityEngine.validateMiniApp(cdnHtml)
        assertFalse(res.valid)
        assertTrue(res.issues.any { it.contains("External <script", ignoreCase = true) })
        assertTrue(res.issues.any { it.contains("External <link", ignoreCase = true) })
        assertTrue(res.issues.any { it.contains("fetch", ignoreCase = true) })
    }

    @Test
    fun rejectsPlaceholdersTruncationAndUndefinedInlineHandlers() {
        val brokenHtml = """
            <!DOCTYPE html><html><head><style>body{color:#fff}</style></head><body>
            <button onclick="startWorkout()">Start</button>
            <p>Charts coming soon</p>
            <script>
              // TODO: implement workout timer
              function otherFn() {
                if (true) {
                  console.log("unclosed");
            </script>
            </body></html>
        """.trimIndent()
        val res = MiniAppQualityEngine.validateMiniApp(brokenHtml)
        assertFalse(res.valid)
        assertTrue(res.issues.any { it.contains("coming soon", ignoreCase = true) })
        assertTrue(res.issues.any { it.contains("TODO", ignoreCase = true) })
        assertTrue(res.issues.any { it.contains("Unclosed '{'", ignoreCase = true) })
        assertTrue(res.issues.any { it.contains("startWorkout") })
    }

    @Test
    fun infersUsesCameraWhenCodeCallsSeeAndAskEvenIfFlagFalse() {
        val camHtml = """
            <!DOCTYPE html><html><head><style>body{background:#07080D}</style></head><body>
            <button onclick="scan()">Scan</button>
            <script>
              function scan() {
                window.Luna.seeAndAsk("What plant is this?", function(res) { console.log(res); });
              }
            </script>
            </body></html>
        """.trimIndent()
        val res = MiniAppQualityEngine.validateMiniApp(camHtml, declaredUsesCamera = false)
        assertTrue("Expected valid camera mini-app: ${res.issues}", res.valid)
        assertTrue("Should infer usesCamera=true from seeAndAsk call", res.effectiveUsesCamera)
    }

    @Test
    fun balancedJsCheckerIgnoresBracesInsideStringsCommentsAndRegex() {
        val js = """
            // Unbalanced { in comment
            /* Another [ in block comment */
            const tpl = `Hello {world} (${'$'}{1 + 2})`;
            const re = /[a-z{(]+/gi;
            function run() { return [1, 2, 3].map(x => ({ v: x })); }
        """.trimIndent()
        assertNull(MiniAppQualityEngine.checkBalancedJsDelimiters(js))
    }

    @Test
    fun injectRuntimeHarnessInjectsCleanlyIntoHeadWithAttributesWithoutDoubleWrapping() {
        val raw = """<!DOCTYPE html><html lang="en"><head data-theme="dark"><title>Test</title></head><body><button>Hi</button></body></html>"""
        val hardened = MiniAppQualityEngine.injectRuntimeHarness(raw)
        assertEquals(1, Regex("<!DOCTYPE html>", RegexOption.IGNORE_CASE).findAll(hardened).count())
        assertTrue(hardened.contains("Content-Security-Policy"))
        assertTrue(hardened.contains("window.Luna ="))
        assertTrue(hardened.contains("reportRuntimeError"))
        assertTrue(hardened.indexOf("window.Luna =") < hardened.indexOf("</head>"))
    }

    @Test
    fun findMiniAppByQuerySupportsNaturalLanguageAndFuzzyMatches() {
        val apps = listOf(
            BuiltInMiniApps.KARUTA_SONG_CAMERA,
            LunaMiniApp(
                id = "custom_breathing_1",
                title = "Zen Breathing Timer",
                iconEmoji = "🧘",
                summary = "4-7-8 calm breathing pacer with gentle chimes",
                htmlCode = "<html><body><button onclick='go()'>Go</button><script>function go(){}</script></body></html>"
            )
        )
        assertEquals("custom_breathing_1", MiniAppQualityEngine.findMiniAppByQuery(apps, "custom_breathing_1")?.id)
        assertEquals("custom_breathing_1", MiniAppQualityEngine.findMiniAppByQuery(apps, "zen breathing timer")?.id)
        assertEquals("custom_breathing_1", MiniAppQualityEngine.findMiniAppByQuery(apps, "open my breathing app")?.id)
        assertEquals("builtin_karuta_song_camera", MiniAppQualityEngine.findMiniAppByQuery(apps, "karuta mini app")?.id)
        assertNull(MiniAppQualityEngine.findMiniAppByQuery(apps, "stock ticker"))
    }

    @Test
    fun promptSummaryAndInspectJsonSurfaceOpenStateSavedDataAndErrors() {
        val customApp = LunaMiniApp(
            id = "habit_tracker_1",
            title = "Water Tracker",
            iconEmoji = "💧",
            summary = "Daily hydration tracker with streaks",
            usesCamera = false,
            htmlCode = """
                <!DOCTYPE html><html><head></head><body>
                <button onclick="addCup()">+1 Cup</button>
                <script>
                  function addCup() {
                    window.Luna.saveData("cups", 3);
                    window.Luna.vibrate(25);
                  }
                </script>
                </body></html>
            """.trimIndent(),
            isBuiltInSample = false
        )

        val summary = MiniAppQualityEngine.buildPromptSummaryBlock(
            apps = listOf(BuiltInMiniApps.KARUTA_SONG_CAMERA, customApp),
            activeMiniAppId = customApp.id
        )
        assertTrue(summary.contains("Karuta Song Camera"))
        assertTrue(summary.contains("Water Tracker"))
        assertTrue(summary.contains("[CURRENTLY OPEN]"))

        val inspect = MiniAppQualityEngine.buildInspectionReport(
            app = customApp,
            isCurrentlyOpen = true,
            savedData = mapOf("cups" to "3"),
            runtimeErrors = listOf("ReferenceError: foo is not defined (line 12)")
        )
        assertEquals("habit_tracker_1", inspect.id)
        assertTrue(inspect.isCurrentlyOpen)
        assertTrue(inspect.healthCheckPassed)
        assertEquals("3", inspect.savedData["cups"])
        assertEquals(1, inspect.runtimeErrors.size)
        assertTrue(inspect.capabilities.contains("persistent_storage"))
        assertTrue(inspect.capabilities.contains("haptics"))
        assertNotNull(inspect.controls)
        assertEquals("+1 Cup", inspect.controls.first())
    }
}
