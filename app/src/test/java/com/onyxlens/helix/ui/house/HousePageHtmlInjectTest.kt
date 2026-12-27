package com.onyxlens.helix.ui.house

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HousePageHtmlInjectTest {

    @Test
    fun injectC4Shim_prependsDoctypeCspAndShimEvenWithHeadInCommentOrUppercase() {
        val commented = """<!-- <head> --><html><head><title>Test</title></head><body></body></html>"""
        val outCommented = injectC4Shim(commented)
        assertTrue(outCommented.startsWith("<!DOCTYPE html>\n"))
        assertTrue(outCommented.contains("Content-Security-Policy"))
        assertTrue(outCommented.indexOf("window.C4") < outCommented.indexOf("<!-- <head> -->"))

        val withDoctype = """<!doctype html><html><HEAD lang="en"><meta charset="utf-8"></HEAD><body></body></html>"""
        val outDoctype = injectC4Shim(withDoctype)
        assertTrue(outDoctype.startsWith("<!DOCTYPE html>\n"))
        assertFalse(outDoctype.contains("<!doctype html>"))
        assertTrue(outDoctype.indexOf("window.C4") < outDoctype.indexOf("""<html>"""))
    }

    @Test
    fun injectC4Shim_prependsDoctypeCspAndShimWhenNoHeadTagPresent() {
        val bare = "<body><p>Hello</p></body>"
        val out = injectC4Shim(bare)
        assertTrue(out.startsWith("<!DOCTYPE html>\n"))
        assertTrue(out.contains("Content-Security-Policy"))
        assertTrue(out.contains("base-uri 'none'"))
        assertFalse(out.contains("RTCPeerConnection"))
        assertTrue(out.contains("window.C4"))
        assertTrue(out.endsWith(bare))
    }

    @Test
    fun buildVarDispatchJs_escapesQuotesNewlinesAndClosingScriptTags() {
        val raw = """{"msg":"hi</script>""" + "\n" + """line2""" + "\u2028" + """"}"""
        val js = buildVarDispatchJs("UI_STATE", raw)
        val expected = """window.onVariable && window.onVariable("UI_STATE", """ +
            """"{\"msg\":\"hi<\/script>\nline2\u2028\"}");"""
        assertEquals(expected, js)
        assertFalse(js.contains("</script>"))
    }

    @Test
    fun handleHouseWebMessage_validatesCommandsAndReplaysSubscriptions() {
        val commands = mutableListOf<String>()
        val replayed = mutableListOf<Pair<String, String>>()
        val vars = mapOf("UI_STATE" to """{"seq":1}""")
        val onCmd: (String) -> Unit = { commands += it }
        val onReplay: (String, String) -> Unit = { k, v -> replayed += k to v }

        handleHouseWebMessage("""{"op":"cmd","cmd":" UI_REFRESH "}""", vars, onCmd, onReplay)
        handleHouseWebMessage("""{"op":"cmd","cmd":"   "}""", vars, onCmd, onReplay)
        handleHouseWebMessage("""{"op":"cmd","cmd":"${"A".repeat(129)}"}""", vars, onCmd, onReplay)
        handleHouseWebMessage("""{"op":"sub","name":"UI_STATE","on":true}""", vars, onCmd, onReplay)
        handleHouseWebMessage("""{"op":"sub","name":"UI_STATE","on":false}""", vars, onCmd, onReplay)
        handleHouseWebMessage("""{"op":"sub","name":"MISSING","on":true}""", vars, onCmd, onReplay)
        handleHouseWebMessage("not-json", vars, onCmd, onReplay)
        handleHouseWebMessage(null, vars, onCmd, onReplay)

        assertEquals(listOf("UI_REFRESH"), commands)
        assertEquals(listOf("UI_STATE" to """{"seq":1}"""), replayed)
    }
}
