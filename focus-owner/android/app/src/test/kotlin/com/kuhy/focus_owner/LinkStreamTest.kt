package com.kuhy.focus_owner

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.random.Random
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/** The phone's end of a stream against the real relay (`phone_link/`), over lines that break. */
class LinkStreamTest {
    private lateinit var relay: Process
    private lateinit var control: Socket
    private var phonePort = 0
    private var adbPort = 0
    private val adbd = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
    private val streams = ConcurrentHashMap<String, LinkStream>()
    private val dials = AtomicInteger()
    @Volatile private var line: TestLine? = null

    private class TestLine(private val socket: Socket, override val got: Long) : LinkLine {
        @Volatile var silent = false
        override val input = object : InputStream() {
            override fun read(): Int = throw IOException("reads whole buffers only")

            override fun read(into: ByteArray, from: Int, count: Int): Int {
                val read = socket.getInputStream().read(into, from, count)
                while (silent && !socket.isClosed) Thread.sleep(5)
                return read
            }
        }
        override val output = object : OutputStream() {
            override fun write(byte: Int) = write(byteArrayOf(byte.toByte()))

            override fun write(data: ByteArray, from: Int, count: Int) {
                if (!silent) socket.getOutputStream().write(data, from, count)
            }
        }

        override fun cut() = socket.close()
    }

    @Before
    fun start() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.firstOrNull { File(it, "phone_link/relay.py").exists() }
        assumeTrue("the PC half is not here", root != null)
        val started = runCatching {
            ProcessBuilder("python3", "-c", RELAY).directory(root).redirectError(ProcessBuilder.Redirect.INHERIT).start()
        }
        assumeTrue("no python3", started.isSuccess)
        relay = started.getOrThrow()
        val (phone, adb) = relay.inputStream.bufferedReader().readLine().split(" ").map(String::toInt)
        phonePort = phone
        adbPort = adb
        thread(isDaemon = true) {
            runCatching {
                while (true) {
                    val socket = adbd.accept()
                    thread(isDaemon = true) { runCatching { socket.use { it.getInputStream().copyTo(it.getOutputStream()) } } }
                }
            }
        }
        val (socket, _) = dial("/link", "X-Run: 1")
        control = socket
        thread(isDaemon = true) {
            runCatching {
                for (text in socket.getInputStream().bufferedReader().lineSequence()) {
                    when (val order = PhoneLinkProtocol.parse(text)) {
                        LinkOrder.Ping -> socket.getOutputStream().write("pong\n".toByteArray())
                        is LinkOrder.Open -> open(order.stream)
                        else -> Unit
                    }
                }
            }
        }
    }

    @After
    fun stop() {
        if (::relay.isInitialized) relay.destroy()
        streams.values.forEach(LinkStream::end)
        adbd.close()
    }

    private fun dial(path: String, more: String): Pair<Socket, String> {
        val socket = Socket(InetAddress.getLoopbackAddress(), phonePort)
        val stamp = (System.currentTimeMillis() / 1000).toString()
        val request = PhoneLinkProtocol.request("h", path, "pw", stamp, "n${dials.incrementAndGet()}", more = more)
        socket.getOutputStream().write(request.toByteArray())
        val answer = StringBuilder()
        while (!answer.endsWith("\r\n\r\n")) {
            val byte = socket.getInputStream().read()
            if (byte < 0) throw IOException("hung up")
            answer.append(byte.toChar())
        }
        if (answer.startsWith("HTTP/1.1 410 ")) throw LinkOver()
        return socket to answer.toString()
    }

    private fun open(name: String) {
        streams[name]?.let { return it.probe() }
        val near = Socket(InetAddress.getLoopbackAddress(), adbd.localPort)
        val stream = LinkStream(near, LinkTimes(quiet = 1_000, hold = 5_000, retry = 20)) { got ->
            val (socket, answer) = dial("/stream/$name", "X-Got: $got")
            TestLine(socket, PhoneLinkProtocol.got(answer)!!).also { line = it }
        }
        streams[name] = stream
        thread(isDaemon = true) {
            stream.run()
            streams.remove(name)
        }
    }

    private fun adb() = Socket(InetAddress.getLoopbackAddress(), adbPort).apply { soTimeout = 15_000 }

    private fun echo(adb: Socket, data: ByteArray): ByteArray {
        thread(isDaemon = true) { runCatching { adb.getOutputStream().write(data) } }
        return adb.getInputStream().readNBytes(data.size)
    }

    private fun until(what: String, check: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!check()) {
            assertTrue(what, System.nanoTime() < end)
            Thread.sleep(10)
        }
    }

    @Test
    fun `a transfer survives a line that breaks again and again`() = adb().use { adb ->
        val big = Random(7).nextBytes(20_000_000)
        val breaking = thread(isDaemon = true) {
            repeat(12) {
                Thread.sleep(40)
                line?.cut()
            }
        }
        assertArrayEquals(big, echo(adb, big))
        breaking.join()
        assertTrue("the line never broke", dials.get() > 5)
    }

    @Test
    fun `a command survives a line that goes silent`() = adb().use { adb ->
        assertEquals("a", String(echo(adb, "a".toByteArray())))
        line!!.silent = true
        assertEquals("typed into the void", String(echo(adb, "typed into the void".toByteArray())))
    }

    @Test
    fun `adb that hangs up ends the phone's side too, and so does adbd`() {
        adb().use { assertEquals("a", String(echo(it, "a".toByteArray()))) }
        until("the phone still holds the stream") { streams.isEmpty() }
        adb().use { adb ->
            assertEquals("b", String(echo(adb, "b".toByteArray())))
            streams.values.single().end()
            assertEquals(-1, runCatching { adb.getInputStream().read() }.getOrDefault(-1))
        }
    }

    private companion object {
        val RELAY = """
            import asyncio
            from phone_link import relay, stream
            stream.QUIET_S = relay.QUIET_S = 1
            stream.ASK_S = 0.2
            async def main():
                link = relay.Relay(relay.Gate("pw"))
                phone = await asyncio.start_server(link.from_phone, "127.0.0.1", 0)
                adb = await asyncio.start_server(link.from_adb, "127.0.0.1", 0)
                print(phone.sockets[0].getsockname()[1], adb.sockets[0].getsockname()[1], flush=True)
                await asyncio.sleep(120)
            asyncio.run(main())
        """.trimIndent()
    }
}
