package com.appcontrol.family

import com.appcontrol.family.router.Envelope
import com.appcontrol.family.router.RouterDns
import com.appcontrol.family.router.RouterException
import com.appcontrol.family.router.RouterLoginException
import com.appcontrol.family.router.TpLinkRouter
import com.appcontrol.family.router.UnsupportedRouterException
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RouterTest {
    private fun each(test: (FakeRouter, TpLinkRouter) -> Unit) = Envelope.entries.forEach { e ->
        val fake = FakeRouter(e, "pä ss&1")
        try { test(fake, TpLinkRouter(fake.address, "pä ss&1").apply { login() }) } finally { fake.stop() }
    }

    @Test fun listsDevicesWithBestNames() = each { fake, router ->
        assertEquals(1, fake.logins)
        val d = router.devices().associateBy { it.mac }
        assertEquals(setOf("10-00-00-00-00-01", "10-00-00-00-00-02"), d.keys)
        assertEquals("LivingRoomTV", d["10-00-00-00-00-01"]!!.name)
        assertEquals("Tablet", d["10-00-00-00-00-02"]!!.name)
        assertEquals("Wi-Fi 5 GHz", d["10-00-00-00-00-02"]!!.connection)
        assertEquals("Archer C6", router.model())
    }

    @Test fun blocksAndUnblocks() = each { fake, router ->
        fake.blackList += "22-22-22-22-22-22" to "Other"
        router.block("10:00:00:00:00:02", "Rafi's tablet & co")
        assertEquals("on", fake.accessControl)
        assertEquals("10-00-00-00-00-02" to "Rafi's tablet & co", fake.blackList.first())
        router.block("10-00-00-00-00-02", "again")
        assertEquals(2, fake.blackList.size)
        val d = router.devices()
        assertTrue(d.single { it.mac == "10-00-00-00-00-02" }.blocked)
        assertFalse(d.single { it.mac == "22-22-22-22-22-22" }.online)
        router.unblock("10-00-00-00-00-02")
        assertEquals(listOf("22-22-22-22-22-22" to "Other"), fake.blackList)
        router.logout()
        assertTrue(fake.loggedOut)
    }

    @Test fun neverTurnsAWhitelistIntoABlacklist() = each { fake, router ->
        fake.accessControl = "on"; fake.accessMode = "white"
        assertThrows(RouterException::class.java) { router.block("10-00-00-00-00-02", "x") }
        assertEquals("white", fake.accessMode)
        assertTrue(fake.blackList.isEmpty())
    }

    @Test fun setsAndRestoresDns() = each { fake, router ->
        router.setDns(RouterDns("185.228.168.168", "185.228.169.168"))
        assertEquals("185.228.168.168" to "185.228.169.168", fake.dns)
        router.setDns(RouterDns("", ""))
        assertEquals("" to "", fake.dns)
    }

    @Test fun wrongPasswordIsTriedOnlyOnce() = Envelope.entries.forEach { e ->
        val fake = FakeRouter(e, "right")
        val error = assertThrows(RouterLoginException::class.java) { TpLinkRouter(fake.address, "wrong").login() }
        assertTrue(error.message!!.contains("9 more tries"))
        assertEquals(1, fake.logins)
        fake.stop()
    }

    @Test fun otherWebServersAreReportedAsUnsupported() {
        val server = MockWebServer()
        repeat(5) { server.enqueue(MockResponse().setBody("<html>")) }
        server.start()
        assertThrows(UnsupportedRouterException::class.java) { TpLinkRouter("127.0.0.1:${server.port}", "x").login() }
        server.shutdown()
    }
}
