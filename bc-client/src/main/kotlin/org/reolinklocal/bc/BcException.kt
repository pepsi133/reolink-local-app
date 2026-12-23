package org.reolinklocal.bc

import java.io.IOException

/** Base class of every error that this client reports. */
public sealed class BcException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** The connection failed, closed, or went silent. */
public class BcDisconnectedException(message: String, cause: Throwable? = null) : BcException(message, cause)

/** The camera did not answer a request in time. The connection can still be good. */
public class BcTimeoutException(message: String) : BcException(message)

/** The camera sent data that does not follow the protocol. */
public class BcProtocolException(message: String, cause: Throwable? = null) : BcException(message, cause)

/** The camera refused a command. */
public class BcStatusException(public val command: Int, public val status: Int) :
    BcException("The camera answered command $command with status $status")

/**
 * The camera refused the login.
 *
 * Do not retry automatically: the camera counts failed logins and locks the account.
 */
public class BcLoginException(
    public val reason: Reason,
    public val status: Int,
    /** Attempts that remain before the lockout, if the camera reports them. */
    public val remainingAttempts: Int?,
) : BcException("Login refused: $reason (status $status, remaining attempts: ${remainingAttempts ?: "unknown"})") {
    public enum class Reason { BAD_CREDENTIALS, REFUSED, TOO_MANY_USERS, OTHER }
}
