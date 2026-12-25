package org.reolinklocal.bc

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger

/**
 * A logged-in session with one camera over TCP port 9000.
 *
 * All functions are safe to call from any coroutine. The flows are cold: a stream starts when you
 * collect the flow, and stops when you cancel the collection.
 */
public class BcClient private constructor(
    private val connection: BcConnection,
    public val deviceInfo: DeviceInfo,
) {
    // The camera keeps one seek position for the whole session, so only one playback can run.
    private val playbackLock = Mutex()
    private val downloadLock = Mutex()
    private val searchLock = Mutex()
    private val seekSequence = AtomicInteger((System.currentTimeMillis() / 1000).toInt())

    private val alarmStates = MutableStateFlow<Map<Int, Set<String>>?>(null)
    private val lights = MutableStateFlow<Map<Int, Boolean>>(emptyMap())
    private val alarmLock = Mutex()
    private val talkLock = Mutex()
    private var watchesAlarms = false

    init {
        connection.onPush = ::readPush
    }

    public val isOpen: Boolean get() = connection.isOpen

    /**
     * What the camera detects now on [channel], for example `md` (motion), `people`, `vehicle`, `dog_cat` or
     * `visitor`. The names are the same as in [Recording.triggers]. An empty set means that nothing happens.
     *
     * The first value comes when the camera sends its state, a moment after the first collection. The flow has no
     * normal end. It fails with [BcDisconnectedException] when the connection closes. This changes no setting.
     */
    public fun alarms(channel: Int = 0): Flow<Set<String>> = channelFlow {
        watchPushes()
        launch { throw connection.closed.await() }
        alarmStates.filterNotNull().map { it[channel].orEmpty() }.distinctUntilChanged().collect { send(it) }
    }

    /**
     * Tells if the white light on [channel] is on, each time that this changes.
     *
     * One tested camera sends its state a moment after the first collection. Another camera can send it only when
     * the light changes. Until then the state is unknown and the flow is silent. The flow has no normal end. It fails with [BcDisconnectedException] when the connection
     * closes. This changes no setting.
     */
    public fun lightStates(channel: Int = 0): Flow<Boolean> = channelFlow {
        watchPushes()
        launch { throw connection.closed.await() }
        lights.mapNotNull { it[channel] }.distinctUntilChanged().collect { send(it) }
    }

    /** Asks the camera for its state messages. One request is enough for all of them, for the whole connection. */
    private suspend fun watchPushes() = alarmLock.withLock {
        if (!watchesAlarms) {
            connection.request(Command.ALARM_WATCH).requireOk()
            watchesAlarms = true
        }
    }

    private fun readPush(message: BcMessage) {
        if (message.payload.isEmpty()) return
        when (message.command) {
            Command.ALARM_STATE -> readAlarms(message)
            Command.LIGHT_STATE -> readLights(message)
        }
    }

    /** The names of the list and of its items are not known, so this looks only at the shape. */
    private fun readLights(message: BcMessage) {
        val seen = mutableMapOf<Int, Boolean>()
        for (item in message.xml().children.flatMap { it.children }) {
            // This message says "channel", not "channelId" as most others do.
            val channel = item.int("channel") ?: continue
            seen[channel] = (item.int("status") ?: continue) == 1
        }
        lights.update { it + seen }
    }

    private fun readAlarms(message: BcMessage) {
        val list = message.xml().find("AlarmEventList") ?: return
        // A camera with two lenses has one entry for each lens. A list can leave channels out: they keep their state.
        val seen = mutableMapOf<Int, MutableSet<String>>()
        for (event in list.children("AlarmEvent")) {
            val names = seen.getOrPut(event.int("channelId") ?: continue) { mutableSetOf() }
            names += alarmNames(event.string("status")) + alarmNames(event.string("AItype"))
            event.child("smartAiTypeList")?.children("smartAiType")?.forEach { names += alarmNames(it.string("type")) }
        }
        alarmStates.update { it.orEmpty() + seen }
    }

    private fun alarmNames(list: String?): List<String> =
        list.orEmpty().split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() && it != "none" }

    /** Live video and audio. The first record is [MediaRecord.StreamInfo]. The flow has no normal end. */
    public fun live(quality: StreamQuality, channel: Int = 0): Flow<MediaRecord> = flow {
        val handle = quality.handle(channel)
        val start = XmlWriter.body("Preview") {
            leaf("channelId", channel)
            leaf("handle", handle)
            leaf("streamType", quality.wireName)
            leaf("policy", "newestIFrame")
        }
        stream(Command.LIVE_START, start, stop = {
            connection.request(
                Command.LIVE_STOP,
                XmlWriter.body("Preview") {
                    leaf("channelId", channel)
                    leaf("handle", handle)
                },
            )
        }) { emit(it) }
    }

    /** Days of [month] that have at least one recording. */
    public suspend fun recordingDays(month: YearMonth, channel: Int = 0): Set<LocalDate> {
        val body = XmlWriter.body("DayRecords") {
            time("startTime", month.atDay(1).atStartOfDay())
            time("endTime", month.atEndOfMonth().atTime(23, 59, 59))
            node("DayRecordList") {
                node("DayRecord") {
                    leaf("index", 0)
                    leaf("channelId", channel)
                }
            }
        }
        val days = connection.request(Command.RECORDING_DAYS, body).requireOk().xml().find("dayTypeList")
        return days?.children("dayType").orEmpty()
            .mapNotNull { it.int("index") }
            .filter { it in 0 until month.lengthOfMonth() }
            .mapTo(sortedSetOf()) { month.atDay(it + 1) }
    }

    /** All recordings of one day, oldest first. */
    public suspend fun recordings(day: LocalDate, quality: StreamQuality, channel: Int = 0): List<Recording> =
        searchLock.withLock {
            val open = XmlWriter.body("FileInfoList") {
                node("FileInfo") {
                    leaf("searchAITrack", 0)
                    leaf("channelId", channel)
                    leaf("streamType", quality.wireName)
                    leaf("recordType", RECORD_TYPES.joinToString(", "))
                    node("fileRecordType") { RECORD_TYPES.forEach { leaf("i", it) } }
                    time("startTime", day.atStartOfDay())
                    time("endTime", day.atTime(23, 59, 59))
                }
            }
            val opened = connection.request(Command.FILE_SEARCH_OPEN, open)
            if (opened.status in STATUS_NO_FILES) return emptyList()
            val handle = opened.requireOk().xml().find("FileInfo")?.int("handle")
                ?: throw BcProtocolException("The file search returned no handle")
            val next = XmlWriter.body("FileInfoList") {
                node("FileInfo") {
                    leaf("channelId", channel)
                    leaf("searchAITrack", 0)
                    leaf("handle", handle)
                }
            }
            try {
                val found = mutableListOf<Recording>()
                repeat(MAX_PAGES) {
                    val page = connection.request(Command.FILE_SEARCH_NEXT, next)
                    if (page.status in STATUS_NO_FILES) return found.sortedBy { it.start }
                    page.requireOk()
                    val files = if (page.payload.isEmpty()) emptyList() else {
                        page.xml().find("FileInfoList")?.children("FileInfo").orEmpty()
                    }
                    if (files.isEmpty()) return found.sortedBy { it.start }
                    files.mapNotNullTo(found) { it.toRecording(channel, quality) }
                }
                throw BcProtocolException("The file search did not end after $MAX_PAGES pages")
            } finally {
                // The camera allows only a few open searches, so close this one in every case.
                cleanUp { connection.request(Command.FILE_SEARCH_CLOSE, next) }
            }
        }

    /**
     * Plays [recording] from [from]. To seek, cancel the flow and call this function again with the
     * new time. A second playback waits until the first one stops.
     *
     * The video starts at the key frame that is nearest to [from], so it can start before or after it.
     * The camera sends the first seconds at once and then about in real time, so the player must use the timestamps.
     * The flow ends shortly after the last record.
     *
     * With a [speed] above 1, the timestamps still count the time of the recording, and the camera sends that many
     * seconds of it in one second. It can then send only the key frames, and no sound.
     *
     * The camera renames its newest recording while it grows. If this function fails with status 400, read the
     * list again.
     */
    public fun play(recording: Recording, from: LocalDateTime = recording.start, speed: Int = 1): Flow<MediaRecord> = flow {
        require(speed in PLAY_SPEEDS) { "The speed must be one of $PLAY_SPEEDS" }
        playbackLock.withLock {
            val sequence = seekSequence.incrementAndGet()
            val seek = XmlWriter.body("ReplaySeek") {
                leaf("channelId", recording.channel)
                leaf("seq", sequence)
                time("seekTime", from)
            }
            connection.request(Command.PLAY_SEEK, seek).requireOk()

            // Old firmware lists no Id for a file, and refuses a play that names one (status 400). It wants the
            // details of the file first, and then the play with the message number of that request and with the
            // start time of the file. Source: the protocol notes of nvrview.
            val number = if (recording.id != recording.name) null else {
                val details = XmlWriter.body("FileInfoList") {
                    node("FileInfo") {
                        leaf("channelId", recording.channel)
                        leaf("name", recording.name)
                        leaf("supportSub", recording.quality.supportSub)
                        leaf("playSpeed", speed)
                        leaf("streamType", recording.quality.wireName)
                    }
                }
                val exchange = connection.open(Command.FILE_DETAILS, details)
                try {
                    exchange.receive().requireOk()
                } finally {
                    exchange.close()
                }
                exchange.number
            }
            val start = XmlWriter.body("FileInfoList") {
                node("FileInfo") {
                    leaf("channelId", recording.channel)
                    if (number == null) leaf("Id", recording.id)
                    leaf("supportSub", recording.quality.supportSub)
                    if (number == null) leaf("playSpeed", speed)
                    leaf("streamType", recording.quality.wireName)
                    if (number != null) {
                        time("startTime", recording.start)
                        leaf("playSpeed", speed)
                    }
                }
            }
            val remaining = Duration.between(from, recording.end)
            // With key frames only, the last timestamp is up to one more key frame interval before the end.
            val tolerance = if (speed == 1) END_TOLERANCE else FAST_END_TOLERANCE
            var firstMicros: Long? = null
            var lastMicros = 0L
            stream(Command.PLAY_START, start, number = number, mayEnd = {
                firstMicros != null && lastMicros - firstMicros!! >= remaining.minus(tolerance).toMillis() * 1000
            }, stop = {
                connection.request(
                    Command.PLAY_STOP,
                    XmlWriter.body("FileInfoList") {
                        node("FileInfo") {
                            leaf("channelId", recording.channel)
                            leaf("name", recording.name)
                            leaf("streamType", recording.quality.wireName)
                        }
                    },
                )
            }) { record ->
                if (record is MediaRecord.Video) {
                    if (firstMicros == null) firstMicros = record.timestampMicros
                    lastMicros = record.timestampMicros
                }
                emit(record)
            }
        }
    }

    /**
     * Downloads the recordings between [start] and [end] (camera local time) as fast as the camera
     * can send them. The flow ends normally after the last record.
     */
    public fun download(
        start: LocalDateTime,
        end: LocalDateTime,
        quality: StreamQuality,
        channel: Int = 0,
    ): Flow<DownloadEvent> = flow {
        require(start < end) { "The start of the range must be before its end" }
        downloadLock.withLock {
            val body = XmlWriter.body("FileInfoList") {
                node("FileInfo") {
                    leaf("channelId", channel)
                    leaf("supportSub", quality.supportSub)
                    leaf("streamType", quality.wireName)
                    time("startTime", start)
                    time("endTime", end)
                }
            }
            stream(
                Command.DOWNLOAD_START,
                body,
                stop = { connection.request(Command.DOWNLOAD_STOP) },
                onInfo = { info ->
                    val file = info.find("FileInfo")
                    val high = file?.long("sizeH") ?: 0
                    val low = file?.long("sizeL") ?: 0
                    emit(DownloadEvent.Started((high shl 32) + low, file?.int("FileCount") ?: 0))
                },
            ) { emit(DownloadEvent.Media(it)) }
        }
    }

    /**
     * One picture of the recordings, from the first key frame at or after [time]. The flow gives a
     * [MediaRecord.StreamInfo] and one [MediaRecord.Video], and then it ends. It is empty if the camera has no
     * recording there. This does not disturb a playback, but its answer waits behind the video of one.
     */
    public fun cover(time: LocalDateTime, quality: StreamQuality, channel: Int = 0): Flow<MediaRecord> = flow {
        val body = XmlWriter.body("CoverPreview") {
            leaf("channelId", channel)
            leaf("desc", 0)
            leaf("streamType", quality.wireName)
            time("startTime", time)
            time("endTime", time.plusSeconds(COVER_SECONDS))
            node("frameList") { leaf("frameNo", 1) }
        }
        try {
            stream(Command.COVER, body, stop = {}) { emit(it) }
        } catch (e: BcStatusException) {
            if (e.status !in STATUS_NO_FILES) throw e
        }
    }

    /**
     * Starts to turn the camera. It turns until [stopTurn], or until it reaches the end of its range, so always call
     * [stopTurn] after this, also after a cancel. [speed] is from 1 (slow) to [PTZ_MAX_SPEED].
     */
    public suspend fun turn(direction: PtzDirection, speed: Int = PTZ_DEFAULT_SPEED, channel: Int = 0) {
        require(speed in 1..PTZ_MAX_SPEED) { "The speed must be from 1 to $PTZ_MAX_SPEED" }
        ptz(direction.wireName, speed, channel)
    }

    /** Stops a move of [turn]. */
    public suspend fun stopTurn(channel: Int = 0): Unit = ptz("stop", null, channel)

    private suspend fun ptz(command: String, speed: Int?, channel: Int) {
        val body = XmlWriter.body("PtzControl") {
            leaf("channelId", channel)
            if (speed != null) leaf("speed", speed)
            leaf("command", command)
        }
        connection.request(Command.PTZ_MOVE, body, channelExtension(channel)).requireOk()
    }

    /** The saved positions of a camera that can turn. This only reads. */
    public suspend fun presets(channel: Int = 0): List<PtzPreset> {
        val reply = connection.request(Command.PTZ_PRESETS, extension = channelExtension(channel)).requireOk()
        if (reply.payload.isEmpty()) return emptyList()
        // The camera lists all its places for positions. Only the ones with a name are in use.
        return reply.xml().find("presetList")?.children("preset").orEmpty().mapNotNull {
            PtzPreset(it.int("id") ?: return@mapNotNull null, it.string("name") ?: return@mapNotNull null)
        }
    }

    /** Turns the camera to a saved position. The answer comes before the camera arrives. */
    public suspend fun goTo(preset: PtzPreset, channel: Int = 0): Unit = preset(preset.id, "toPos", null, channel)

    /**
     * Saves the present position in the camera under [id] and [name]. This changes the configuration of the camera,
     * and it replaces a position that has the same [id].
     */
    public suspend fun savePreset(id: Int, name: String, channel: Int = 0): PtzPreset {
        require(id in 0 until PTZ_PRESET_PLACES) { "The id must be from 0 to ${PTZ_PRESET_PLACES - 1}" }
        require(name.isNotBlank() && name.length <= PTZ_PRESET_NAME_LENGTH) { "The name must have 1 to $PTZ_PRESET_NAME_LENGTH characters" }
        preset(id, "setPos", name, channel)
        return PtzPreset(id, name)
    }

    /** Deletes a saved position from the camera. This changes the configuration of the camera. */
    public suspend fun deletePreset(preset: PtzPreset, channel: Int = 0): Unit = preset(preset.id, "delPos", preset.name, channel)

    private suspend fun preset(id: Int, command: String, name: String?, channel: Int) {
        val body = XmlWriter.body("PtzPreset") {
            leaf("channelId", channel)
            node("presetList") {
                node("preset") {
                    leaf("id", id)
                    leaf("command", command)
                    if (name != null) leaf("name", name)
                }
            }
        }
        connection.request(Command.PTZ_PRESET, body, channelExtension(channel)).requireOk()
    }

    /** The SD cards and disks of the camera. An empty list means that it has none. This only reads. */
    public suspend fun storage(): List<Storage> {
        val reply = connection.request(Command.STORAGE).requireOk()
        if (reply.payload.isEmpty()) return emptyList()
        return reply.xml().find("HddInfoList")?.children("HddInfo").orEmpty().map {
            // The camera splits a size in gigabytes and megabytes. Older ones send only the gigabytes.
            fun megabytes(whole: String, rest: String) = (it.long(whole) ?: 0) * 1024 + (it.long(rest) ?: 0)
            Storage(
                number = it.int("number") ?: 0,
                totalMegabytes = megabytes("capacity", "capacityM"),
                freeMegabytes = megabytes("remainSize", "remainSizeM"),
                isFormatted = it.int("format") == 1,
                isMounted = it.int("mount") == 1,
            )
        }
    }

    /** The clock of the camera. This only reads. */
    public suspend fun clock(): CameraClock {
        val general = connection.request(Command.CLOCK_GET).requireOk().xml().find("SystemGeneral")
        return CameraClock(general?.clockTime() ?: throw BcProtocolException("The camera sent no time"), LocalDateTime.now())
    }

    /**
     * Sets the clock of the camera to [time], in the local time of the camera. This changes a setting of the camera.
     * The time zone and the date format of the camera stay as they are.
     *
     * @throws BcStatusException if the account is not allowed to change settings
     */
    public suspend fun setClock(time: LocalDateTime) {
        val old = connection.request(Command.CLOCK_GET).requireOk().xml().find("SystemGeneral")
            ?: throw BcProtocolException("The camera sent no time")
        val body = XmlWriter.body("SystemGeneral") {
            // The camera wants these three back as they are. Source of the list: reolink_aio (MIT).
            for (name in listOf("timeZone", "osdFormat", "timeFormat")) old.string(name)?.let { leaf(name, it) }
            leaf("year", time.year)
            leaf("month", time.monthValue)
            leaf("day", time.dayOfMonth)
            leaf("hour", time.hour)
            leaf("minute", time.minute)
            leaf("second", time.second)
        }
        connection.request(Command.CLOCK_SET, body).requireOk()
    }

    private fun XmlNode.clockTime(): LocalDateTime? = try {
        LocalDateTime.of(
            int("year") ?: return null, int("month") ?: return null, int("day") ?: return null,
            int("hour") ?: return null, int("minute") ?: return null, int("second") ?: return null,
        )
    } catch (_: java.time.DateTimeException) {
        null
    }

    /**
     * How the camera selects between color and black and white. This only reads. The result is null if the camera has
     * no such setting, refuses the request, or reports a value that this client does not know.
     */
    public suspend fun dayNightMode(channel: Int = 0): DayNightMode? {
        val reply = connection.request(Command.PICTURE_GET, extension = channelExtension(channel))
        if (reply.status != STATUS_OK || reply.payload.isEmpty()) return null
        // Other parts of the document also have a mode, so look only in this one.
        val dayNight = reply.xml().find("InputAdvanceCfg")?.child("DayNight")
        return DayNightMode.fromWire(dayNight?.string("mode"))
    }

    /**
     * Sets the day and night mode of the picture. This changes the configuration of the camera.
     * The other picture settings stay as they are.
     *
     * @throws BcStatusException if the camera refuses the change
     * @throws BcProtocolException if the camera has no such setting
     */
    public suspend fun setDayNightMode(mode: DayNightMode, channel: Int = 0): Unit = changeSetting(
        Command.PICTURE_GET, Command.PICTURE_SET, listOf("InputAdvanceCfg", "DayNight", "mode"), mode.wireName, channel,
    )

    /**
     * True if the status light, the small LED of the camera, is on. This only reads. The result is null if the camera
     * has no such setting, refuses the request, or reports a value that this client does not know.
     */
    public suspend fun statusLight(channel: Int = 0): Boolean? {
        val reply = connection.request(Command.LED_GET, extension = channelExtension(channel))
        if (reply.status != STATUS_OK || reply.payload.isEmpty()) return null
        return when (reply.xml().find("LedState")?.string("lightState")?.lowercase()) {
            LIGHT_ON -> true
            LIGHT_OFF -> false
            else -> null
        }
    }

    /**
     * Switches the status light on or off. This changes the configuration of the camera.
     * The infrared light keeps its setting.
     *
     * @throws BcStatusException if the camera refuses the change
     * @throws BcProtocolException if the camera has no such setting
     */
    public suspend fun setStatusLight(on: Boolean, channel: Int = 0): Unit = changeSetting(
        Command.LED_GET, Command.LED_SET, listOf("LedState", "lightState"), if (on) LIGHT_ON else LIGHT_OFF, channel,
    )

    /** Reads a document with [get], changes the text of the element at [path], and sends the rest back as it was. */
    private suspend fun changeSetting(get: Int, set: Int, path: List<String>, value: String, channel: Int) {
        val extension = channelExtension(channel)
        // One change at a time: a second one must read the document that the first one wrote.
        settingChange.withLock {
            val reply = connection.request(get, extension = extension).requireOk()
            // A document that the reader cannot read is not sent back.
            reply.xml()
            // This character set maps each byte to one character and back, so no other byte of the document changes.
            val changed = replaceXmlText(String(reply.payload, Charsets.ISO_8859_1), path, value)
                ?: throw BcProtocolException("The camera sent no ${path.last()}")
            connection.request(set, changed.toByteArray(Charsets.ISO_8859_1), extension).requireOk()
        }
    }

    private val settingChange = Mutex()

    /**
     * The zoom and focus positions of a camera with a motorized lens. This only reads.
     *
     * @throws BcStatusException if the camera has no such lens
     */
    public suspend fun lens(channel: Int = 0): LensState {
        // This request has no body. The channel is in the extension.
        val reply = connection.request(Command.LENS_STATE, extension = channelExtension(channel)).requireOk()
        if (reply.payload.isEmpty()) return LensState(null, null)
        val xml = reply.xml()
        fun range(name: String): LensRange? {
            val node = xml.find(name) ?: return null
            val min = node.int("minPos") ?: return null
            val max = node.int("maxPos") ?: return null
            return if (max > min) LensRange(min, max, (node.int("curPos") ?: min).coerceIn(min, max)) else null
        }
        return LensState(range("zoom"), range("focus"))
    }

    /** Moves the zoom motor to [position], a value in [LensState.zoom]. The camera then focuses by itself. */
    public suspend fun moveZoom(position: Int, channel: Int = 0): Unit = moveLens("zoomPos", position, channel)

    /** Moves the focus motor to [position], a value in [LensState.focus]. */
    public suspend fun moveFocus(position: Int, channel: Int = 0): Unit = moveLens("focusPos", position, channel)

    private suspend fun moveLens(command: String, position: Int, channel: Int) {
        val body = XmlWriter.body("StartZoomFocus") {
            leaf("channelId", channel)
            leaf("command", command)
            leaf("movePos", position)
        }
        connection.request(Command.LENS_MOVE, body).requireOk()
    }

    /**
     * The white light of the camera, or null if it has none. This only reads.
     *
     * The camera does not tell in a reply if the light is on now. It reports that only in an event, see [lightStates].
     */
    public suspend fun spotlight(channel: Int = 0): Spotlight? {
        // A camera without a white light also answers the requests for the light, and accepts a switch. Only this
        // number tells the difference. Measured: 38 with a white light (RLC-811A), 64 without one.
        val abilities = connection.request(Command.ABILITIES)
        if (abilities.status != STATUS_OK || abilities.payload.isEmpty()) return null
        val item = abilities.xml().find("Support")?.children("item")?.firstOrNull { it.int("chnID") == channel }
        val lights = item?.int("ledCtrl") ?: return null
        if (lights and WHITE_LIGHT_BITS != WHITE_LIGHT_BITS) return null
        val reply = connection.request(Command.SPOTLIGHT_STATE, extension = channelExtension(channel))
        if (reply.status != STATUS_OK || reply.payload.isEmpty()) return null
        val task = reply.xml().find("FloodlightTask") ?: return null
        return Spotlight(task.int("duration")?.takeIf { it > 0 } ?: SPOTLIGHT_SECONDS)
    }

    /**
     * Switches the white light on or off by hand. This changes no stored setting of the camera.
     *
     * The camera switches the light off by itself after [Spotlight.secondsOn].
     */
    public suspend fun setSpotlight(on: Boolean, channel: Int = 0) {
        val body = XmlWriter.body("FloodlightManual") {
            leaf("channelId", channel)
            leaf("status", if (on) 1 else 0)
            leaf("duration", SPOTLIGHT_SECONDS)
        }
        // The camera refuses this request with status 400 if the extension is missing.
        connection.request(Command.SPOTLIGHT_SWITCH, body, channelExtension(channel)).requireOk()
    }

    /**
     * True if the camera has a speaker and accepts talk in the format of this client. This only reads.
     *
     * The talk formats alone do not tell that: a camera without a speaker lists the same format.
     */
    public suspend fun canTalk(channel: Int = 0): Boolean {
        val abilities = connection.request(Command.ABILITIES)
        if (abilities.status != STATUS_OK || abilities.payload.isEmpty()) return false
        if (abilities.xml().find("Support")?.int("audioTalk") != 1) return false
        val formats = connection.request(Command.TALK_ABILITY, extension = channelExtension(channel))
        if (formats.status != STATUS_OK || formats.payload.isEmpty()) return false
        return formats.xml().find("audioConfigList")?.children("audioConfig").orEmpty().any {
            it.string("audioType") == "adpcm" && it.int("sampleRate") == TALK_RATE && it.int("samplePrecision") == 16 &&
                it.int("lengthPerEncoder") == TALK_SAMPLES && it.string("soundTrack") == "mono"
        }
    }

    /**
     * Plays [sound] on the speaker of the camera, until the flow ends. Call it only if [canTalk] is true.
     *
     * Each array has [TALK_SAMPLES] samples of 16-bit mono sound at [TALK_RATE]. The flow must give them in real
     * time, as a microphone does. After the end of the flow, this function sends silence for a short time, because
     * the camera plays about one second late and drops what it did not play when the talk closes. A cancel closes
     * the talk at once. Only one talk runs at a time in a session.
     */
    public suspend fun talk(sound: Flow<ShortArray>, channel: Int = 0) {
        talkLock.withLock {
            val open = XmlWriter.body("TalkConfig") {
                leaf("channelId", channel)
                leaf("duplex", "FDX")
                leaf("audioStreamMode", "followVideoStream")
                node("audioConfig") {
                    leaf("audioType", "adpcm")
                    leaf("sampleRate", TALK_RATE)
                    leaf("samplePrecision", 16)
                    leaf("lengthPerEncoder", TALK_SAMPLES)
                    leaf("soundTrack", "mono")
                }
            }
            try {
                // Inside the try block: after a cancel during this request, the camera can have an open talk.
                connection.request(Command.TALK_OPEN, open, channelExtension(channel)).requireOk()
                val coder = AdpcmCoder()
                val extension = XmlWriter.document {
                    node("Extension", "1.1") {
                        leaf("binaryData", 1)
                        leaf("channelId", channel)
                    }
                }
                // Sound records have the message number 0, and their sound data is not encrypted.
                suspend fun post(samples: ShortArray) {
                    val record = coder.record(samples)
                    connection.post(BcFrame(Command.TALK_SOUND, 0, BcFrame.FLAGS_REQUEST, connection.cipher.encrypt(extension, 0), record))
                }
                var sent = 0
                sound.collect {
                    require(it.size == TALK_SAMPLES) { "A talk record needs $TALK_SAMPLES samples" }
                    post(it)
                    sent++
                }
                if (sent > 0) repeat(TALK_TAIL_RECORDS) {
                    post(ShortArray(TALK_SAMPLES))
                    delay(TALK_SAMPLES * 1_000L / TALK_RATE)
                }
            } finally {
                cleanUp { connection.request(Command.TALK_CLOSE, extension = channelExtension(channel)) }
            }
        }
    }

    private fun channelExtension(channel: Int): ByteArray =
        XmlWriter.document { node("Extension", "1.1") { leaf("channelId", channel) } }

    /** Logs out and closes the connection. Running flows fail with [BcDisconnectedException]. */
    public suspend fun close() {
        withContext(NonCancellable) {
            try {
                withTimeoutOrNull(LOGOUT_TIMEOUT) {
                    val body = XmlWriter.body("LoginUser") { leaf("userVer", 1) }
                    connection.request(Command.LOGOUT, body)
                }
            } catch (_: BcException) {
                // The connection is already gone.
            } finally {
                connection.close()
            }
        }
    }

    /** Starts a media stream, passes on its records, and always sends the stop command. */
    private suspend fun stream(
        command: Int,
        body: ByteArray,
        stop: suspend () -> Unit,
        mayEnd: () -> Boolean = { false },
        onInfo: suspend (XmlNode) -> Unit = {},
        number: Int? = null,
        onRecord: suspend (MediaRecord) -> Unit,
    ) {
        val demuxer = MediaDemuxer()
        val exchange = connection.open(command, body, reuse = number)
        try {
            while (true) {
                val message = exchange.receive(mayEnd) ?: return
                when {
                    message.isMedia -> for (record in demuxer.feed(message.payload)) onRecord(record)
                    message.status == STATUS_END -> return
                    message.status != STATUS_OK -> throw BcStatusException(command, message.status)
                    message.payload.isNotEmpty() -> onInfo(message.xml())
                }
            }
        } finally {
            exchange.close()
            cleanUp { stop() }
        }
    }

    public companion object {
        public const val DEFAULT_PORT: Int = 9000

        /** Samples in each array of [talk]. */
        public const val TALK_SAMPLES: Int = 1024

        /** Samples in a second of the sound of [talk]. */
        public const val TALK_RATE: Int = 16_000

        /** About 1.5 s of silence after the sound. */
        private const val TALK_TAIL_RECORDS = 24

        private const val MAX_PAGES = 500

        /** Source of the range: reolink_aio (MIT). */
        public const val PTZ_MAX_SPEED: Int = 64
        public const val PTZ_DEFAULT_SPEED: Int = 32

        /** Seen in the answer of one camera. Source: the protocol notes of nvrview. */
        public const val PTZ_PRESET_PLACES: Int = 64
        public const val PTZ_PRESET_NAME_LENGTH: Int = 31

        /** The speeds of [play]. Source: the protocol notes of nvrview. */
        public val PLAY_SPEEDS: List<Int> = listOf(1, 2, 4, 8, 16)

        /** The camera looks for a picture in a range of this length. */
        private const val COVER_SECONDS = 10L

        /** Bits 1 and 2 of `ledCtrl`. Source of the meaning: reolink_aio (MIT). */
        private const val WHITE_LIGHT_BITS = 0b110

        /** The values of `lightState`. */
        private const val LIGHT_ON = "open"
        private const val LIGHT_OFF = "close"

        /** The camera of the test (RLC-811A) ignores this value in a switch request, and uses its own setting. */
        private const val SPOTLIGHT_SECONDS = 180

        /** A playback starts at a key frame, so it can be shorter than the recording by one key frame interval. */
        private val END_TOLERANCE: Duration = Duration.ofSeconds(5)
        private val FAST_END_TOLERANCE: Duration = Duration.ofSeconds(12)
        private const val LOGOUT_TIMEOUT = 1_000L
        private const val CLEAN_UP_TIMEOUT = 2_000L

        /** Statuses that mean "no (more) files" in a file search. */
        private val STATUS_NO_FILES = setOf(STATUS_END, 400)

        private val RECORD_TYPES = listOf(
            "manual", "sched", "io", "md", "people", "face", "vehicle", "dog_cat", "visitor", "other", "package",
            "crossline", "intrusion", "loitering", "legacy", "loss",
        )

        /**
         * Connects and logs in. It tries the login once only.
         *
         * @throws BcLoginException if the camera refuses the login
         * @throws BcDisconnectedException if the camera is not reachable
         */
        public suspend fun connect(
            host: String,
            credentials: BcCredentials,
            port: Int = DEFAULT_PORT,
            timeouts: BcTimeouts = BcTimeouts(),
        ): BcClient {
            val connection = BcConnection.open(host, port, timeouts)
            try {
                return BcClient(connection, login(connection, credentials))
            } catch (e: Throwable) {
                connection.close()
                throw e
            }
        }

        /**
         * Exchanges the code of a [ShareLink] for a permanent account on the camera. It sends the code once only.
         * [label] is the name of this device in the list of shared users of the camera.
         *
         * @throws BcLoginException if the camera refuses the code
         */
        public suspend fun redeem(
            host: String,
            authCode: String,
            label: String,
            port: Int = DEFAULT_PORT,
            timeouts: BcTimeouts = BcTimeouts(),
        ): SharedAccount {
            val connection = BcConnection.open(host, port, timeouts)
            try {
                val hello = hello(connection)
                val reply = loginRequest(connection, hello) {
                    leaf("authType", "getAccesskey")
                    node("AuthInfo") {
                        leaf("authCode", BcHash.login(authCode, hello.nonce))
                        leaf("phoneModel", label)
                    }
                }
                if (reply.status != STATUS_OK) throw loginError(reply)
                val info = reply.xml().find("accessInfo")
                val cipher = BcCipher.Aes(BcHash.aesKey(hello.nonce, authCode))
                fun value(name: String): String {
                    val bytes = try {
                        Base64.getDecoder().decode(info?.string(name).orEmpty())
                    } catch (e: IllegalArgumentException) {
                        throw BcProtocolException("The camera sent a bad account", e)
                    }
                    val text = String(cipher.decrypt(bytes, 0), Charsets.UTF_8).substringBefore('\u0000')
                    if (text.isEmpty()) throw BcProtocolException("The camera sent no account")
                    return text
                }
                return SharedAccount(value("userName"), value("accesskey"))
            } finally {
                connection.close()
            }
        }

        private class Hello(val nonce: String, val mode: Int)

        private suspend fun hello(connection: BcConnection): Hello {
            val hello = connection.send(BcFrame.handshake(number = 0)).let { exchange ->
                try {
                    exchange.receive()
                } finally {
                    exchange.close()
                }
            }
            if (hello.flags ushr 16 != BcFrame.CLASS_HANDSHAKE_REPLY) throw loginError(hello)
            val nonce = hello.xml().find("Encryption")?.string("nonce")
                ?: throw BcProtocolException("The camera sent no login nonce")

            // The low byte is the encryption mode: 0 none, 1 XOR, 2 and 3 AES, 0x1X full AES.
            return Hello(nonce, hello.status and 0xff)
        }

        private suspend fun login(connection: BcConnection, credentials: BcCredentials): DeviceInfo {
            val hello = hello(connection)
            val nonce = hello.nonce
            val mode = hello.mode
            // Set the cipher before the login. The camera can push encrypted events right after it.
            connection.cipher = when {
                mode == 0 -> BcCipher.Plain
                mode == 1 -> BcCipher.Xor
                mode == 2 || mode == 3 || mode and 0xf0 == 0x10 ->
                    BcCipher.Aes(BcHash.aesKey(nonce, credentials.password))
                else -> throw BcProtocolException("Unknown encryption mode $mode")
            }

            val reply = loginRequest(connection, hello) {
                if (credentials.isShared) leaf("authType", "authLogin")
                leaf("userName", BcHash.login(credentials.user, nonce))
                leaf("password", BcHash.login(credentials.password, nonce))
                leaf("userVer", 1)
            }
            if (reply.status != STATUS_OK) throw loginError(reply)
            val info = reply.xml().find("DeviceInfo")
            return DeviceInfo(
                type = info?.string("type"),
                channelCount = info?.int("channelNum") ?: 1,
                hasStorage = (info?.int("sdCard") ?: 0) > 0 || (info?.int("diskNum") ?: 0) > 0,
                ptzMode = info?.string("ptzMode"),
            )
        }

        private suspend fun loginRequest(
            connection: BcConnection,
            hello: Hello,
            loginUser: XmlWriter.() -> Unit,
        ): BcMessage {
            val document = XmlWriter.document {
                node("body") {
                    node("LoginUser", "1.1", loginUser)
                    node("LoginNet", "1.1") {
                        leaf("type", "LAN")
                        leaf("udpPort", 0)
                    }
                }
            }
            val cipher = if (hello.mode == 0) BcCipher.Plain else BcCipher.Xor
            val exchange = connection.send(
                BcFrame(Command.LOGIN, 0, BcFrame.FLAGS_REQUEST, ByteArray(0), cipher.encrypt(document, 0)),
            )
            try {
                return exchange.receive()
            } finally {
                exchange.close()
            }
        }

        private fun loginError(reply: BcMessage): BcLoginException {
            val remaining = try {
                if (reply.payload.isEmpty()) null else reply.xml().find("LoginErrInfo")?.int("remainTimes")
            } catch (_: BcProtocolException) {
                null
            }
            val reason = when (reply.status) {
                401 -> BcLoginException.Reason.BAD_CREDENTIALS
                406 -> BcLoginException.Reason.REFUSED
                409 -> BcLoginException.Reason.TOO_MANY_USERS
                else -> BcLoginException.Reason.OTHER
            }
            return BcLoginException(reason, reply.status, remaining)
        }

        private fun XmlNode.toRecording(channel: Int, quality: StreamQuality): Recording? {
            val name = string("name").orEmpty()
            return Recording(
                channel = int("channelId") ?: channel,
                // Old firmware has no Id. The name then has the same function.
                id = string("Id") ?: name.ifEmpty { return null },
                name = name,
                quality = StreamQuality.fromWire(string("streamType")) ?: quality,
                start = time("startTime") ?: return null,
                end = time("endTime") ?: return null,
                sizeBytes = ((long("sizeH") ?: 0) shl 32) + (long("sizeL") ?: 0),
                triggers = string("recordType").orEmpty()
                    .split(',')
                    .map { it.trim() }
                    .filterTo(linkedSetOf()) { it.isNotEmpty() && it != "none" },
            )
        }

        /** Sends a stop command even if the caller was cancelled. A failure here must not hide the real error. */
        private suspend fun cleanUp(block: suspend () -> Unit) {
            withContext(NonCancellable) {
                try {
                    withTimeoutOrNull(CLEAN_UP_TIMEOUT) { block() }
                } catch (_: BcException) {
                    // The camera drops the stream when the connection closes.
                }
            }
        }
    }
}
