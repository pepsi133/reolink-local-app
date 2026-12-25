package org.reolinklocal.bc

import java.time.LocalDateTime

/** Login data of one camera. [toString] does not show the values. */
public class BcCredentials(
    internal val user: String,
    internal val password: String,
    /** True for an account from [BcClient.redeem]. The camera refuses it as a normal user. */
    internal val isShared: Boolean = false,
) {
    init {
        require(user.isNotEmpty()) { "The user name is empty" }
    }

    override fun toString(): String = "BcCredentials(***)"
}

/** An account that the camera created for a shared user. Use it with `BcCredentials(user, accessKey, isShared = true)`. */
public class SharedAccount(public val user: String, public val accessKey: String) {
    override fun toString(): String = "SharedAccount(***)"
}

/** Stream quality. The names in the official app are Clear, Balanced and Fluent. */
public enum class StreamQuality(internal val wireName: String, private val tier: Int) {
    /** "Clear" */
    MAIN("mainStream", 0),

    /** "Balanced". Not every camera has it. */
    EXTERN("externStream", 4),

    /** "Fluent" */
    SUB("subStream", 1),
    ;

    /** Recordings: with 1, the camera sends the sub stream file, whatever the stream name says. */
    internal val supportSub: Int get() = if (this == MAIN) 0 else 1

    internal fun handle(channel: Int): Int = (tier shl 8) or channel

    internal companion object {
        fun fromWire(name: String?): StreamQuality? = entries.firstOrNull { it.wireName.equals(name, ignoreCase = true) }
    }
}

/** What the camera says about itself in the login reply. */
public class DeviceInfo(
    /** For example `ipc` or `nvr`. */
    public val type: String?,
    public val channelCount: Int,
    public val hasStorage: Boolean,
    /** For example `af` for a motorized lens, `pt` for a pan and tilt motor, or `none`. */
    public val ptzMode: String?,
) {
    /** True if the camera can turn. */
    public val hasPanTilt: Boolean get() = ptzMode?.startsWith("pt", ignoreCase = true) == true
}

/** The range and the position of a zoom or focus motor, in steps of the camera. */
public class LensRange(public val min: Int, public val max: Int, public val position: Int)

/** A part is null if the camera does not report it. */
public class LensState(public val zoom: LensRange?, public val focus: LensRange?)

/** A direction for the pan and tilt motor. */
public enum class PtzDirection(internal val wireName: String) {
    LEFT("left"), RIGHT("right"), UP("up"), DOWN("down")
}

/** A position that is saved in the camera under [name]. */
public class PtzPreset(public val id: Int, public val name: String)

/**
 * One SD card or disk of the camera. The sizes are in megabytes, as the camera reports them.
 * A card that is not [isFormatted] or not [isMounted] records nothing.
 */
public class Storage(
    public val number: Int,
    public val totalMegabytes: Long,
    public val freeMegabytes: Long,
    public val isFormatted: Boolean,
    public val isMounted: Boolean,
)

/** The clock of the camera in its own local time, and [readAt], the time of this computer at the moment of the answer. */
public class CameraClock(public val time: LocalDateTime, public val readAt: LocalDateTime)

/** How the camera selects between a color picture and a black and white one. */
public enum class DayNightMode(internal val wireName: String) {
    /** Color by day, black and white in the dark. */
    AUTO("auto"),
    COLOR("color"),
    BLACK_AND_WHITE("blackAndWhite"),
    ;

    internal companion object {
        fun fromWire(name: String?): DayNightMode? = entries.firstOrNull { it.wireName.equals(name, ignoreCase = true) }
    }
}

/** A white light that the client can switch. The camera switches it off by itself [secondsOn] after a switch-on. */
public class Spotlight(public val secondsOn: Int)

/** One recording on the SD card. The times are camera local time. */
public class Recording(
    public val channel: Int,
    /** Path on the camera. The play command needs it. Old firmware has none: this is then the same as [name]. */
    public val id: String,
    /** Short name. The stop command needs it. */
    public val name: String,
    public val quality: StreamQuality,
    public val start: LocalDateTime,
    public val end: LocalDateTime,
    public val sizeBytes: Long,
    /** Why the camera recorded, for example `md` (motion), `people` or `vehicle`. */
    public val triggers: Set<String>,
)

public sealed interface DownloadEvent {
    /** Always the first event. */
    public class Started(public val sizeBytes: Long, public val fileCount: Int) : DownloadEvent

    public class Media(public val record: MediaRecord) : DownloadEvent
}
