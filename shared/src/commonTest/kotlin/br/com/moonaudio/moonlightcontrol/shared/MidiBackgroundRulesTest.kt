package br.com.moonaudio.moonlightcontrol.shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FakeKeepAlive(var allow: Boolean = true) : MidiKeepAlive {
    val events = mutableListOf<String>()
    override fun start(): Boolean {
        events += "start"
        return allow
    }
    override fun update(ports: List<String>) {
        events += "ports $ports"
    }
    override fun background(on: Boolean) {
        events += "background $on"
    }
    override fun stop() {
        events += "stop"
    }
}

class MidiBackgroundRulesTest {

    private val keepAlive = FakeKeepAlive()
    private val rules = MidiBackgroundRules(keepAlive)

    @Test
    fun runsOnlyWhileReading() {
        assertFalse(rules.wentToBackground()) // not reading: nothing to pause, nothing started
        rules.cameToForeground()
        assertEquals(emptyList(), keepAlive.events)

        rules.readingStarted()
        assertTrue(rules.isKeepAliveRunning)
        rules.readingStopped()
        assertFalse(rules.isKeepAliveRunning)
        assertEquals(listOf("start", "ports []", "background false", "stop"), keepAlive.events)
    }

    @Test
    fun backgroundKeepsReadingWithTheKeepAlive() {
        rules.readingStarted()
        rules.portsChanged(listOf("SINCO"))
        assertFalse(rules.wentToBackground(), "reading goes on")
        rules.cameToForeground()
        assertEquals(
            listOf("start", "ports []", "background false", "ports [SINCO]", "background true", "background false"),
            keepAlive.events,
        )
    }

    @Test
    fun withoutTheKeepAliveBackgroundPausesAsBefore() {
        val refused = FakeKeepAlive(allow = false)
        val r = MidiBackgroundRules(refused)
        r.readingStarted()
        assertFalse(r.isKeepAliveRunning)
        assertTrue(r.wentToBackground(), "reading must pause")
        r.portsChanged(listOf("SINCO"))
        assertEquals(listOf("start"), refused.events)
    }

    @Test
    fun startedWhileInTheBackgroundIsBackgroundAtOnce() {
        rules.wentToBackground()
        rules.readingStarted() // e.g. the page reloaded behind another app
        assertEquals(listOf("start", "ports []", "background true"), keepAlive.events)
    }

    @Test
    fun startTwiceStartsOnce() {
        rules.readingStarted()
        rules.readingStarted()
        assertEquals(1, keepAlive.events.count { it == "start" })
    }

    @Test
    fun stopForgetsThePorts() {
        rules.readingStarted()
        rules.portsChanged(listOf("SINCO"))
        rules.readingStopped()
        rules.readingStarted()
        assertEquals("ports []", keepAlive.events[keepAlive.events.lastIndexOf("start") + 1])
    }
}
