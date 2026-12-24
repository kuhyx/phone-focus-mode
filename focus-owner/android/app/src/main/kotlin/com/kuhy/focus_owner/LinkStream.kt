package com.kuhy.focus_owner

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket
import java.nio.ByteBuffer
import kotlin.concurrent.thread

/** One connection to the PC; a [LinkStream] uses it until it breaks. */
internal interface LinkLine {
    val input: InputStream
    val output: OutputStream

    /** How many of the stream's bytes the PC had when it took this line. */
    val got: Long

    /** Ends both directions at once, also one that hangs. */
    fun cut()
}

/** The PC has ended this stream: a new line cannot help. */
internal class LinkOver : IOException("the PC ended the call")

/** How patient a [LinkStream] is, in milliseconds. */
internal class LinkTimes(
    /** A line that owes an answer and stays silent this long is dead. */
    val quiet: Long = 15_000,
    /** adb waits this long for a new line; then the stream is over. */
    val hold: Long = 300_000,
    /** How long after traffic the line is still watched, and how often it is asked. */
    val active: Long = 30_000,
    val ping: Long = 10_000,
    val retry: Long = 1_000,
)

/**
 * One adb connection that outlives the phone's network, the phone's end of
 * `phone_link/stream.py`: adbd's socket [near] stays open while the line to
 * the PC is replaced under it. Each end counts the bytes it got and keeps what
 * the other end has not confirmed; a new line starts by sending that again.
 * Kept free of Android so it is unit-testable.
 *
 * [dial] gets the bytes received so far and blocks until there is a line; it
 * throws [LinkOver] when the PC knows no such stream, and any other
 * [IOException] to be called again. [onTraffic] runs while data moves.
 */
internal class LinkStream(
    private val near: Socket,
    private val times: LinkTimes = LinkTimes(),
    private val onTraffic: () -> Unit = {},
    private val dial: (got: Long) -> LinkLine,
) {
    /** Java's own class: Kotlin's `Any` has no `wait`. */
    @Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN")
    private val lock = Object()

    /** What adbd said from [base] to [end]; the PC has confirmed all before [base]. */
    private val kept by lazy { ByteArray(WINDOW) }
    private var base = 0L
    private var end = 0L

    /** Bytes that came from the PC, and how many of them adbd has taken. */
    private var got = 0L
    private var given = 0L
    private val inbox = ArrayDeque<ByteArray>()

    private var line: LinkLine? = null
    private var over = false
    private var nearEnded = false
    private var farEnded = false

    /** All about the line in use: what it carried, and what was heard and asked when. */
    private var sent = 0L
    private var confirmed = -1L
    private var saidBye = false
    private var answerDue = false
    private var probeDue = false
    private var owedMs = NEVER
    private var heardMs = 0L
    private var pingedMs = 0L
    private var trafficMs = NEVER

    /** Lives until adbd or the PC hangs up, or until no line came for [LinkTimes.hold]. */
    fun run() {
        helper("read", ::readNear)
        helper("write", ::writeNear)
        helper("watch", ::watch)
        try {
            var lostMs = now()
            while (!isOver()) {
                try {
                    carry(dial(synchronized(lock) { got }))
                    lostMs = now()
                } catch (_: LinkOver) {
                    break
                } catch (_: IOException) {
                    if (now() - lostMs >= times.hold) break
                    synchronized(lock) { if (!over) lock.wait(times.retry) }
                }
            }
            synchronized(lock) {
                val untilMs = now() + times.quiet
                while (farEnded && inbox.isNotEmpty() && now() < untilMs) lock.wait(times.retry)
            }
        } finally {
            end()
        }
    }

    /** Hangs up on both sides. */
    fun end() {
        synchronized(lock) {
            over = true
            lock.notifyAll()
        }
        cut()
        runCatching { near.close() }
    }

    /** Drops the line, not the stream: [run] dials again. */
    fun cut() {
        synchronized(lock) { line }?.let(::drop)
    }

    /** Finds out whether the line still works; the PC asks when it hears nothing. */
    fun probe() = synchronized(lock) {
        probeDue = true
        lock.notifyAll()
    }

    private fun carry(fresh: LinkLine) {
        synchronized(lock) {
            if (over || fresh.got < base || fresh.got > end) {
                over = true
                lock.notifyAll()
                runCatching { fresh.cut() }
                return
            }
            line = fresh
            confirm(fresh.got)
            sent = fresh.got
            confirmed = -1
            saidBye = false
            answerDue = false
            probeDue = false
            heardMs = now()
            pingedMs = heardMs
            owedMs = if (base < end) heardMs else NEVER
            lock.notifyAll()
        }
        helper("receive") { receive(fresh) }
        try {
            while (true) {
                val next = next(fresh) ?: break
                fresh.output.write(next)
                if (next[0].toInt() != PING) onTraffic()
            }
        } catch (_: Exception) {
            // The next line sends it again.
        } finally {
            drop(fresh)
        }
    }

    private fun drop(old: LinkLine) {
        synchronized(lock) {
            if (line === old) line = null
            lock.notifyAll()
        }
        runCatching { old.cut() }
    }

    /** The next frame for [mine], as soon as there is one; null once it is no longer the line in use. */
    private fun next(mine: LinkLine): ByteArray? = synchronized(lock) {
        while (true) {
            if (over || line !== mine) return null
            val now = now()
            if (farEnded) {
                over = true
                owe(now)
                return frame(BYE, 0)
            }
            if (answerDue || confirmed != given) {
                answerDue = false
                confirmed = given
                return frame(ACK, given)
            }
            if (sent < end) {
                val from = (sent % WINDOW).toInt()
                val count = minOf(end - sent, FRAME.toLong(), (WINDOW - from).toLong()).toInt()
                sent += count
                trafficMs = now
                return frame(DATA, count.toLong(), kept, from, count)
            }
            if (nearEnded && !saidBye) {
                saidBye = true
                owe(now)
                return frame(BYE, 0)
            }
            if (probeDue || pingDue(now)) {
                probeDue = false
                pingedMs = now
                owe(now)
                return frame(PING, 0)
            }
            // Without recent traffic nothing here wakes the phone.
            lock.wait(if (owedMs != NEVER || active(now)) times.quiet / 15 else 0)
        }
        @Suppress("UNREACHABLE_CODE")
        null
    }

    /** Data alone gets no answer while the PC's adb is busy; a ping always does. */
    private fun pingDue(now: Long): Boolean {
        val quiet = now - maxOf(heardMs, pingedMs, owedMs)
        return if (owedMs != NEVER) quiet >= times.quiet / 3 else active(now) && quiet >= times.ping
    }

    private fun active(now: Long) = trafficMs != NEVER && now - trafficMs < times.active

    private fun owe(now: Long) {
        if (owedMs == NEVER) owedMs = now
        lock.notifyAll()
    }

    private fun receive(mine: LinkLine) {
        try {
            val input = DataInputStream(BufferedInputStream(mine.input, 4 * FRAME))
            while (true) {
                val kind = input.readUnsignedByte()
                val value = input.readLong()
                if (kind > BYE || kind == DATA && (value < 0 || value > WINDOW)) throw IOException("a broken frame")
                val data = if (kind == DATA) ByteArray(value.toInt()).also(input::readFully) else null
                synchronized(lock) {
                    // A late frame of an old line comes again on the new one.
                    if (line !== mine) return
                    heardMs = now()
                    if (data != null) {
                        got += data.size
                        inbox.add(data)
                        trafficMs = heardMs
                    }
                    if (kind == ACK) confirm(value)
                    if (kind == PING) answerDue = true
                    if (kind == BYE) farEnded = true
                    if (base == end && !saidBye) owedMs = NEVER
                    lock.notifyAll()
                }
            }
        } catch (_: Exception) {
            // The line broke, and TLS may throw anything when cut; [run] dials again.
        } finally {
            drop(mine)
        }
    }

    private fun confirm(total: Long) {
        if (total > end) throw IOException("more confirmed than sent")
        if (total > base) base = total
    }

    private fun readNear() {
        try {
            val input = near.getInputStream()
            while (true) {
                val (from, room) = synchronized(lock) {
                    while (!over && end - base >= WINDOW) lock.wait()
                    if (over) return
                    val from = (end % WINDOW).toInt()
                    from to minOf(WINDOW - (end - base), (WINDOW - from).toLong()).toInt()
                }
                // Outside the lock: nobody reads past [end].
                val count = input.read(kept, from, room)
                if (count < 0) break
                synchronized(lock) {
                    if (base == end) owe(now())
                    end += count
                    lock.notifyAll()
                }
            }
        } catch (_: IOException) {
            // adbd is gone, which is an end like any other.
        }
        nearEnds()
    }

    private fun writeNear() {
        try {
            val output = near.getOutputStream()
            while (true) {
                val data = synchronized(lock) {
                    while (!over && inbox.isEmpty()) lock.wait()
                    inbox.firstOrNull() ?: return
                }
                output.write(data)
                synchronized(lock) {
                    inbox.removeFirst()
                    given += data.size
                    lock.notifyAll()
                }
            }
        } catch (_: IOException) {
            synchronized(lock) { inbox.clear() }
            nearEnds()
        }
    }

    private fun nearEnds() = synchronized(lock) {
        nearEnded = true
        lock.notifyAll()
    }

    /** Cuts a line that owes an answer for too long; its reader and writer may both hang on it. */
    private fun watch() {
        while (true) {
            val dead = synchronized(lock) {
                val current = line
                if (over && current == null) return
                when {
                    current == null || owedMs == NEVER -> null.also { lock.wait() }
                    now() - maxOf(heardMs, owedMs) >= times.quiet -> current
                    else -> null.also { lock.wait(times.quiet / 15) }
                }
            }
            dead?.let(::drop)
        }
    }

    private fun isOver() = synchronized(lock) { over }

    /** Stands still while the phone sleeps, so a sleep never makes a line look dead. */
    private fun now() = System.nanoTime() / 1_000_000

    private fun helper(name: String, job: () -> Unit) =
        thread(name = "phone-link-$name", isDaemon = true, block = job)

    private fun frame(kind: Int, value: Long, data: ByteArray = NOTHING, from: Int = 0, count: Int = 0): ByteArray =
        ByteBuffer.allocate(HEAD + count).put(kind.toByte()).putLong(value).put(data, from, count).array()

    private companion object {
        const val DATA = 0
        const val ACK = 1
        const val PING = 2
        const val BYE = 3
        const val HEAD = 9

        /** Small, so that even a very slow line shows progress before it counts as dead. */
        const val FRAME = 8_192

        /** How much one end sends ahead of what the other end confirmed. */
        const val WINDOW = 1_048_576
        const val NEVER = Long.MIN_VALUE
        val NOTHING = ByteArray(0)
    }
}
