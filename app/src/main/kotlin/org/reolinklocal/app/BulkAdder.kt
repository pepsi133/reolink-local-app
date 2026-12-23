package org.reolinklocal.app

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.reolinklocal.bc.BcLoginException
import java.io.IOException

class AddResult(val outcome: Outcome, val code: Int? = null, val remainingAttempts: Int? = null) {
    enum class Outcome { ADDED, WRONG_PASSWORD, TOO_MANY_USERS, REFUSED, NOT_REACHABLE, NOT_SENT_AGAIN }
}

/**
 * Gives one login to several cameras.
 *
 * A camera counts failed logins and locks the account. So each call of [add] sends exactly one login to each
 * camera, and a login that a camera refused is never sent to that camera again.
 *
 * [login] logs in once and logs out. It throws [BcLoginException] if the camera refuses the login, and another
 * [IOException] if the camera does not answer.
 */
class BulkAdder(private val login: suspend (Target, user: String, password: String) -> Unit) {
    private data class Attempt(val target: Target, val user: String, val password: String)

    private val refused = mutableSetOf<Attempt>()

    /** [onResult] gets one result for each camera, in the context of the caller. One failure does not stop the others. */
    suspend fun add(targets: List<Target>, user: String, password: String, onResult: (Target, AddResult) -> Unit) {
        val parallel = Semaphore(PARALLEL_LOGINS)
        coroutineScope {
            for (target in targets.distinct()) {
                launch { onResult(target, parallel.withPermit { tryOnce(Attempt(target, user, password)) }) }
            }
        }
    }

    private suspend fun tryOnce(attempt: Attempt): AddResult {
        if (synchronized(refused) { attempt in refused }) return AddResult(AddResult.Outcome.NOT_SENT_AGAIN)
        return try {
            login(attempt.target, attempt.user, attempt.password)
            AddResult(AddResult.Outcome.ADDED)
        } catch (e: CancellationException) {
            throw e
        } catch (e: BcLoginException) {
            val outcome = when (e.reason) {
                BcLoginException.Reason.BAD_CREDENTIALS -> AddResult.Outcome.WRONG_PASSWORD
                BcLoginException.Reason.TOO_MANY_USERS -> AddResult.Outcome.TOO_MANY_USERS
                else -> AddResult.Outcome.REFUSED
            }
            // The camera did not count a login that it refused only because of its user limit.
            if (outcome != AddResult.Outcome.TOO_MANY_USERS) synchronized(refused) { refused += attempt }
            AddResult(outcome, e.status, e.remainingAttempts)
        } catch (_: IOException) {
            AddResult(AddResult.Outcome.NOT_REACHABLE)
        }
    }

    private companion object {
        const val PARALLEL_LOGINS = 4
    }
}
