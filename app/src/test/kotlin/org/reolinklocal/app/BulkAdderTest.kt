package org.reolinklocal.app

import kotlinx.coroutines.runBlocking
import org.reolinklocal.bc.BcDisconnectedException
import org.reolinklocal.bc.BcLoginException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals

class BulkAdderTest {
    private val good = Target("192.0.2.10")
    private val locked = Target("192.0.2.11")
    private val off = Target("192.0.2.12")
    private val full = Target("192.0.2.13")
    private val sent = CopyOnWriteArrayList<Pair<Target, String>>()

    /** A camera fleet: [locked] knows no password, [off] does not answer, [full] has no free session. */
    private val adder = BulkAdder { target, _, password ->
        sent += target to password
        when {
            target == off -> throw BcDisconnectedException("no answer")
            target == full -> throw BcLoginException(BcLoginException.Reason.TOO_MANY_USERS, 409, null)
            target == locked || password != "right" -> throw BcLoginException(BcLoginException.Reason.BAD_CREDENTIALS, 401, 9)
        }
    }

    private fun add(targets: List<Target>, password: String = "right") = runBlocking {
        val results = mutableMapOf<Target, AddResult>()
        adder.add(targets, "viewer", password) { target, result -> check(results.put(target, result) == null) }
        results.mapValues { it.value.outcome }
    }

    @Test
    fun eachCameraGetsOneLoginAndOneResult() {
        val results = add(listOf(good, locked, off, full, good))
        assertEquals(
            mapOf(
                good to AddResult.Outcome.ADDED,
                locked to AddResult.Outcome.WRONG_PASSWORD,
                off to AddResult.Outcome.NOT_REACHABLE,
                full to AddResult.Outcome.TOO_MANY_USERS,
            ),
            results,
        )
        assertEquals(setOf(good, locked, off, full), sent.map { it.first }.toSet())
        assertEquals(4, sent.size)
    }

    @Test
    fun theCameraReportsTheTriesThatRemain() = runBlocking {
        var result: AddResult? = null
        adder.add(listOf(locked), "viewer", "right") { _, it -> result = it }
        assertEquals(9, result?.remainingAttempts)
        assertEquals(401, result?.code)
    }

    @Test
    fun aRefusedLoginIsNotSentToThatCameraAgain() {
        add(listOf(good, locked), "wrong")
        assertEquals(2, sent.size)
        val again = add(listOf(good, locked), "wrong")
        assertEquals(AddResult.Outcome.NOT_SENT_AGAIN, again[good])
        assertEquals(AddResult.Outcome.NOT_SENT_AGAIN, again[locked])
        assertEquals(2, sent.size)
    }

    @Test
    fun theUserCanSendAnotherPassword() {
        add(listOf(good), "wrong")
        assertEquals(mapOf(good to AddResult.Outcome.ADDED), add(listOf(good), "right"))
        assertEquals(listOf(good to "wrong", good to "right"), sent.toList())
    }

    @Test
    fun aCameraThatDidNotAnswerCanBeAskedAgain() {
        add(listOf(off, full))
        add(listOf(off, full))
        assertEquals(4, sent.size)
    }

    @Test
    fun manyCamerasAllGetAResult() {
        val many = List(40) { Target("192.0.2.${it + 100}") }
        assertEquals(40, add(many).count { it.value == AddResult.Outcome.ADDED })
        assertEquals(40, sent.size)
    }
}
