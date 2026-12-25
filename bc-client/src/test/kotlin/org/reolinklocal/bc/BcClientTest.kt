package org.reolinklocal.bc

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class BcClientTest {
    private val credentials = BcCredentials("viewer", "Zażółć-test_1!")
    private var camera = FakeCamera()

    @AfterTest
    fun closeCamera() = camera.close()

    private fun session(timeouts: BcTimeouts = BcTimeouts(reply = 2_000), block: suspend (BcClient) -> Unit) = runBlocking {
        camera.start()
        withTimeout(20_000) {
            val client = BcClient.connect("127.0.0.1", credentials, camera.port, timeouts)
            try {
                block(client)
            } finally {
                client.close()
            }
        }
    }

    // Login

    @Test
    fun logsInWithEveryEncryptionMode() {
        for (mode in listOf(0x01, 0x02, 0x03, 0x12)) {
            camera.close()
            camera = FakeCamera(mode = mode)
            camera.on(Command.RECORDING_DAYS) { xml("DayRecords") { } }
            session { client ->
                assertEquals("ipc", client.deviceInfo.type)
                assertEquals("af", client.deviceInfo.ptzMode)
                assertTrue(client.deviceInfo.hasStorage)
                assertEquals(emptySet(), client.recordingDays(YearMonth.of(2026, 12)))
            }
            assertEquals(listOf(Command.LOGIN, Command.RECORDING_DAYS, Command.LOGOUT), camera.commands())
        }
    }

    @Test
    fun aWrongPasswordIsReportedAfterOneAttempt() = runBlocking {
        camera.start()
        val error = assertFailsWith<BcLoginException> {
            BcClient.connect("127.0.0.1", BcCredentials("viewer", "wrong-secret"), camera.port)
        }
        assertEquals(BcLoginException.Reason.BAD_CREDENTIALS, error.reason)
        assertEquals(9, error.remainingAttempts)
        assertFalse(error.toString().contains("wrong-secret"))
        assertEquals(listOf(Command.LOGIN), camera.commands())
    }

    @Test
    fun aShareCodeGivesAnAccountThatCanLogIn() = runBlocking {
        camera.close()
        camera = FakeCamera(authCode = "123456789").start()
        val account = BcClient.redeem("127.0.0.1", "123456789", "test phone", camera.port)
        assertEquals("viewer", account.user)
        assertEquals("test phone", camera.requests.single().xml?.find("AuthInfo")?.string("phoneModel"))
        BcClient.connect("127.0.0.1", BcCredentials(account.user, account.accessKey, isShared = true), camera.port).close()
        assertFailsWith<BcLoginException> {
            BcClient.connect("127.0.0.1", BcCredentials(account.user, account.accessKey), camera.port)
        }
        assertFalse(account.toString().contains("viewer"))
    }

    @Test
    fun aWrongShareCodeIsSentOnce() = runBlocking {
        camera.close()
        camera = FakeCamera(authCode = "123456789").start()
        val error = assertFailsWith<BcLoginException> { BcClient.redeem("127.0.0.1", "987654321", "x", camera.port) }
        assertEquals(BcLoginException.Reason.BAD_CREDENTIALS, error.reason)
        assertEquals(1, camera.requests.size)
    }

    @Test
    fun credentialsDoNotShowTheirValues() {
        assertFalse(credentials.toString().contains("viewer"))
        assertFalse(credentials.toString().contains("test_1"))
    }

    @Test
    fun aClosedPortIsReported() = runBlocking<Unit> {
        camera.close()
        assertFailsWith<BcDisconnectedException> { BcClient.connect("127.0.0.1", credentials, camera.port) }
    }

    // Recordings

    @Test
    fun recordingDaysStartAtIndexZero() {
        camera.on(Command.RECORDING_DAYS) { request ->
            assertEquals(LocalDateTime.of(2026, 2, 28, 23, 59, 59), request.xml!!.find("DayRecords")!!.time("endTime"))
            xml("DayRecords") {
                node("DayRecordList") {
                    node("DayRecord") {
                        node("dayTypeList") {
                            for (day in listOf(0, 27, 28)) node("dayType") { leaf("index", day); leaf("type", "normal") }
                        }
                    }
                }
            }
        }
        session { client ->
            val expected = setOf(LocalDate.of(2026, 2, 1), LocalDate.of(2026, 2, 28))
            assertEquals(expected, client.recordingDays(YearMonth.of(2026, 2)), "index 28 is not a day of this month")
        }
    }

    private fun XmlWriter.file(index: Int) = node("FileInfo") {
        leaf("channelId", 0)
        leaf("name", "01$index")
        leaf("Id", "/mnt/sda/$index.mp4")
        leaf("streamType", "subStream")
        leaf("recordType", "md, people")
        leaf("sizeL", 10)
        leaf("sizeH", 1)
        time("startTime", LocalDateTime.of(2026, 12, 22, 1, 0).plusMinutes(index.toLong()))
        time("endTime", LocalDateTime.of(2026, 12, 22, 1, 0, 30).plusMinutes(index.toLong()))
    }

    @Test
    fun recordingsReadEveryPageAndCloseTheSearch() {
        for (end in listOf(200, 300, 400)) {
            camera.close()
            camera = FakeCamera()
            var page = 0
            camera.on(Command.FILE_SEARCH_OPEN) { xml("FileInfoList") { node("FileInfo") { leaf("handle", 4) } } }
            camera.on(Command.FILE_SEARCH_NEXT) { request ->
                assertEquals(4, request.xml!!.find("FileInfo")!!.int("handle"))
                when (page++) {
                    0 -> xml("FileInfoList") { (40..79).forEach { file(it) } }
                    1 -> xml("FileInfoList") { (0..6).forEach { file(it) } }
                    else -> status(end)
                }
            }
            camera.on(Command.FILE_SEARCH_CLOSE) { status(200) }
            session { client ->
                val files = client.recordings(LocalDate.of(2026, 12, 22), StreamQuality.SUB)
                assertEquals(47, files.size)
                assertEquals("/mnt/sda/0.mp4", files.first().id)
                assertEquals((1L shl 32) + 10, files.first().sizeBytes)
                assertEquals(setOf("md", "people"), files.first().triggers)
            }
            assertEquals(1, camera.commands().count { it == Command.FILE_SEARCH_CLOSE })
        }
    }

    @Test
    fun theSearchIsClosedAfterAnErrorToo() {
        camera.on(Command.FILE_SEARCH_OPEN) { xml("FileInfoList") { node("FileInfo") { leaf("handle", 4) } } }
        camera.on(Command.FILE_SEARCH_NEXT) { status(500) }
        camera.on(Command.FILE_SEARCH_CLOSE) { status(200) }
        session { client ->
            val error = assertFailsWith<BcStatusException> {
                client.recordings(LocalDate.of(2026, 12, 22), StreamQuality.SUB)
            }
            assertEquals(500, error.status)
        }
        assertTrue(Command.FILE_SEARCH_CLOSE in camera.commands())
    }

    // Streams

    private val keyFrame = ByteArray(5000) { (it * 5).toByte() }

    @Test
    fun liveDecryptsMediaAndStopsWhenTheCollectorStops() {
        camera.on(Command.LIVE_START) { request ->
            val preview = request.xml!!.find("Preview")!!
            assertEquals("externStream", preview.string("streamType"))
            assertEquals(1024, preview.int("handle"))
            media(MediaBytes.info())
            val frame = MediaBytes.video(key = true, micros = 1, data = keyFrame)
            media(frame.copyOf(4000), encrypted = 1024)
            continuation(frame.copyOfRange(4000, 4500))
            checkedContinuation(frame.copyOfRange(4500, frame.size))
        }
        camera.on(Command.LIVE_STOP) { status(200) }
        session { client ->
            val records = client.live(StreamQuality.EXTERN).take(2).toList()
            assertIs<MediaRecord.StreamInfo>(records[0])
            assertContentEquals(keyFrame, assertIs<MediaRecord.Video>(records[1]).data)
        }
        val stop = camera.requests.single { it.command == Command.LIVE_STOP }
        assertEquals(1024, stop.xml!!.find("Preview")!!.int("handle"))
    }

    @Test
    fun aRefusedStreamReportsTheStatus() {
        camera.on(Command.LIVE_START) { status(400) }
        camera.on(Command.LIVE_STOP) { status(200) }
        session { client ->
            assertEquals(400, assertFailsWith<BcStatusException> { client.live(StreamQuality.MAIN).first() }.status)
        }
    }

    @Test
    fun readsTheLensAndMovesItToAPosition() {
        camera.on(Command.LENS_STATE) {
            xml("StartZoomFocus") {
                node("zoom") { leaf("maxPos", 28); leaf("minPos", 0); leaf("curPos", 7) }
                node("focus") { leaf("maxPos", 223); leaf("minPos", 0); leaf("curPos", 300) }
            }
        }
        camera.on(Command.LENS_MOVE) { status(200) }
        session { client ->
            val lens = client.lens()
            assertEquals(listOf(0, 28, 7), lens.zoom!!.run { listOf(min, max, position) })
            assertEquals(223, lens.focus!!.position)
            client.moveZoom(12)
            client.moveFocus(100)
        }
        val moves = camera.requests.filter { it.command == Command.LENS_MOVE }.map { it.xml!!.find("StartZoomFocus")!! }
        assertEquals(listOf("zoomPos" to 12, "focusPos" to 100), moves.map { it.string("command") to it.int("movePos") })
    }

    @Test
    fun aCameraWithoutAMotorizedLensRefusesTheLensRequest() {
        camera.on(Command.LENS_STATE) { status(400) }
        session { client -> assertEquals(400, assertFailsWith<BcStatusException> { client.lens() }.status) }
    }

    @Test
    fun aLensWithoutARangeIsNoLens() {
        camera.on(Command.LENS_STATE) { xml("StartZoomFocus") { node("zoom") { leaf("maxPos", 0); leaf("minPos", 0) } } }
        session { client -> assertEquals(null, client.lens().zoom) }
    }

    @Test
    fun reportsWhatTheCameraDetectsNow() {
        fun XmlWriter.event(channel: Int, status: String, ai: String) = node("AlarmEvent", "1.1") {
            leaf("channelId", channel); leaf("status", status); leaf("AItype", ai)
        }
        camera.on(Command.ALARM_WATCH) {
            status(200)
            push(Command.ALARM_STATE, "AlarmEventList") { event(0, "none", "none"); event(1, "MD", "people,vehicle") }
            push(Command.ALARM_STATE, "AlarmEventList") { event(0, "MD", "none"); event(0, "none", "dog_cat") }
        }
        // The camera sends a later state by itself. In this test, another request makes it do that.
        camera.on(Command.LENS_STATE) {
            push(Command.ALARM_STATE, "AlarmEventList") { event(0, "none", "none") }
            xml("StartZoomFocus") { }
        }
        session { client ->
            assertEquals(setOf("md", "dog_cat"), client.alarms().first { it.isNotEmpty() })
            assertEquals(setOf("md", "people", "vehicle"), client.alarms(channel = 1).first())
            client.lens()
            assertEquals(emptySet(), client.alarms().first { it.isEmpty() })
        }
        assertEquals(1, camera.commands().count { it == Command.ALARM_WATCH })
    }

    @Test
    fun theAlarmFlowFailsWhenTheConnectionCloses() {
        camera.on(Command.ALARM_WATCH) { status(200); hangUp() }
        session { client -> assertFailsWith<BcDisconnectedException> { client.alarms().first() } }
    }

    private fun XmlWriter.light(channel: Int, status: Int) = node("FloodlightStatus") {
        leaf("channel", channel); leaf("status", status)
    }

    @Test
    fun reportsWhenTheWhiteLightGoesOnAndOff() {
        camera.on(Command.ALARM_WATCH) {
            status(200)
            push(Command.LIGHT_STATE, "FloodlightStatusList") { light(0, 1) }
        }
        // The camera sends a later state by itself. In this test, another request makes it do that.
        camera.on(Command.LENS_STATE) {
            push(Command.LIGHT_STATE, "FloodlightStatusList") { light(0, 0) }
            xml("StartZoomFocus") { }
        }
        session { client ->
            assertEquals(true, client.lightStates().first())
            client.lens()
            assertEquals(false, client.lightStates().first())
        }
    }

    @Test
    fun theLightOfAnotherChannelIsNoStateOfThisChannel() {
        camera.on(Command.ALARM_WATCH) {
            status(200)
            push(Command.LIGHT_STATE, "FloodlightStatusList") { light(1, 1) }
        }
        session { client ->
            assertEquals(true, client.lightStates(channel = 1).first())
            assertEquals(null, withTimeoutOrNull(300) { client.lightStates().first() })
        }
    }

    @Test
    fun readsTheLightStateAlsoWithUnknownElementNames() {
        camera.on(Command.ALARM_WATCH) {
            status(200)
            push(Command.LIGHT_STATE, "SomeOtherList") {
                leaf("count", 2)
                node("thing") { leaf("channel", 0); leaf("status", 1) }
                node("thing") { leaf("channel", 1); leaf("status", 0) }
            }
        }
        session { client ->
            assertEquals(true, client.lightStates().first())
            assertEquals(false, client.lightStates(channel = 1).first())
        }
    }

    @Test
    fun alarmsAndLightStatesShareOneSubscription() {
        camera.on(Command.ALARM_WATCH) {
            status(200)
            push(Command.ALARM_STATE, "AlarmEventList") {
                node("AlarmEvent", "1.1") { leaf("channelId", 0); leaf("status", "MD"); leaf("AItype", "none") }
            }
            push(Command.LIGHT_STATE, "FloodlightStatusList") { light(0, 1) }
        }
        session { client ->
            coroutineScope {
                val alarms = async { client.alarms().first() }
                val light = async { client.lightStates().first() }
                assertEquals(setOf("md"), alarms.await())
                assertEquals(true, light.await())
            }
        }
        assertEquals(1, camera.commands().count { it == Command.ALARM_WATCH })
    }

    @Test
    fun theLightFlowFailsWhenTheConnectionCloses() {
        camera.on(Command.ALARM_WATCH) { status(200); hangUp() }
        session { client -> assertFailsWith<BcDisconnectedException> { client.lightStates().first() } }
    }

    private fun cameraWithTalk(audioTalk: Int) {
        camera.on(Command.ABILITIES) { xml("Support") { leaf("audioTalk", audioTalk) } }
        camera.on(Command.TALK_ABILITY) {
            xml("TalkAbility") {
                node("audioConfigList") {
                    node("audioConfig") {
                        leaf("audioType", "adpcm"); leaf("sampleRate", 16000); leaf("samplePrecision", 16)
                        leaf("lengthPerEncoder", 1024); leaf("soundTrack", "mono")
                    }
                }
            }
        }
        camera.on(Command.TALK_OPEN) { status(200) }
        camera.on(Command.TALK_SOUND) { status(200) }
        camera.on(Command.TALK_CLOSE) { status(200) }
    }

    @Test
    fun talkOpensSendsTheSoundThenSilenceAndCloses() {
        cameraWithTalk(audioTalk = 1)
        session { client ->
            assertTrue(client.canTalk())
            client.talk(flowOf(ShortArray(1024) { 1000 }, ShortArray(1024) { -1000 }))
        }
        val format = camera.requests.single { it.command == Command.TALK_OPEN }.xml!!.find("audioConfig")!!
        assertEquals(listOf("adpcm", "16000", "1024"), listOf("audioType", "sampleRate", "lengthPerEncoder").map { format.string(it) })
        val sound = camera.requests.filter { it.command == Command.TALK_SOUND }
        assertEquals(2 + 24, sound.size)
        assertTrue(sound.all { it.number == 0 && it.payload.size == 528 && String(it.payload, 0, 4, Charsets.US_ASCII) == "01wb" })
        assertTrue(sound[0].payload.drop(16).any { it != 0.toByte() })
        assertEquals(Command.TALK_CLOSE, camera.commands().dropLast(1).last())
    }

    @Test
    fun aCancelledTalkClosesAtOnce() {
        cameraWithTalk(audioTalk = 1)
        session { client ->
            coroutineScope {
                val talk = launch { client.talk(flow { emit(ShortArray(1024)); delay(60_000) }) }
                withTimeout(5_000) { while (camera.commands().none { it == Command.TALK_SOUND }) delay(10) }
                talk.cancel()
                talk.join()
            }
        }
        assertEquals(1, camera.commands().count { it == Command.TALK_SOUND })
        assertTrue(Command.TALK_CLOSE in camera.commands())
    }

    @Test
    fun aCameraWithoutASpeakerCannotTalkAlsoIfItListsTheFormat() {
        cameraWithTalk(audioTalk = 0)
        session { client -> assertFalse(client.canTalk()) }
    }

    @Test
    fun switchesTheSpotlightOnAndOff() {
        camera.on(Command.ABILITIES) { xml("Support") { node("item") { leaf("chnID", 0); leaf("ledCtrl", 38) } } }
        camera.on(Command.SPOTLIGHT_STATE) { xml("FloodlightTask") { leaf("channel", 0); leaf("duration", 90) } }
        camera.on(Command.SPOTLIGHT_SWITCH) { status(200) }
        session { client ->
            assertEquals(90, client.spotlight()?.secondsOn)
            client.setSpotlight(true)
            client.setSpotlight(false)
        }
        val switches = camera.requests.filter { it.command == Command.SPOTLIGHT_SWITCH }.map { it.xml!!.find("FloodlightManual")!! }
        assertEquals(listOf(0 to 1, 0 to 0), switches.map { it.int("channelId") to it.int("status") })
    }

    @Test
    fun aCameraWithoutAWhiteLightHasNoSpotlightAlsoIfItAnswersTheLightRequest() {
        camera.on(Command.ABILITIES) { xml("Support") { node("item") { leaf("chnID", 0); leaf("ledCtrl", 64) } } }
        camera.on(Command.SPOTLIGHT_STATE) { xml("FloodlightTask") { leaf("channel", 0); leaf("duration", 180) } }
        session { client -> assertEquals(null, client.spotlight()) }
        assertFalse(Command.SPOTLIGHT_STATE in camera.commands())
    }

    @Test
    fun readsTheStorageWithSizesInTwoParts() {
        camera.on(Command.STORAGE) {
            xml("HddInfoList") {
                node("HddInfo") {
                    leaf("number", 0); leaf("capacity", 116); leaf("format", 1); leaf("mount", 1)
                    leaf("remainSize", 2); leaf("remainSizeM", 712)
                }
            }
        }
        session { client ->
            val card = client.storage().single()
            assertEquals(116L * 1024, card.totalMegabytes)
            assertEquals(2L * 1024 + 712, card.freeMegabytes)
            assertTrue(card.isFormatted && card.isMounted)
        }
    }

    @Test
    fun aCameraWithoutACardHasNoStorage() {
        camera.on(Command.STORAGE) { status(200) }
        session { client -> assertEquals(emptyList(), client.storage()) }
    }

    @Test
    fun setsTheClockAndKeepsTheTimeZoneAndTheFormats() {
        camera.on(Command.CLOCK_GET) {
            xml("SystemGeneral") {
                leaf("timeZone", -3600); leaf("osdFormat", "DMY"); leaf("year", 2026); leaf("month", 12); leaf("day", 25)
                leaf("hour", 7); leaf("minute", 30); leaf("second", 2); leaf("timeFormat", 0); leaf("language", "English")
            }
        }
        camera.on(Command.CLOCK_SET) { status(200) }
        session { client ->
            assertEquals(LocalDateTime.of(2026, 12, 25, 7, 30, 2), client.clock().time)
            client.setClock(LocalDateTime.of(2027, 1, 2, 3, 4, 5))
        }
        val sent = camera.requests.single { it.command == Command.CLOCK_SET }.xml!!.find("SystemGeneral")!!
        val expected = listOf("-3600", "DMY", "0", "2027", "1", "2", "3", "4", "5")
        assertEquals(expected, listOf("timeZone", "osdFormat", "timeFormat", "year", "month", "day", "hour", "minute", "second").map(sent::string))
        assertEquals(null, sent.string("language"))
    }

    @Test
    fun aRefusedClockChangeIsAnError() {
        camera.on(Command.CLOCK_GET) { xml("SystemGeneral") { leaf("timeZone", 0) } }
        camera.on(Command.CLOCK_SET) { status(401) }
        session { client -> assertFailsWith<BcStatusException> { client.setClock(LocalDateTime.of(2027, 1, 2, 3, 4, 5)) } }
    }

    /** Invented values in the structure of a real reply. The zero at the end must also come back. */
    private fun pictureSettings(mode: String) = """
        <?xml version="1.0" encoding="UTF-8" ?>
        <body>
        <VideoInput version="1.1">
        <channelId>0</channelId>
        <bright>128</bright>
        </VideoInput>
        <InputAdvanceCfg version="1.1">
        <channelId>0</channelId>
        <PowerLineFrequency><mode>50hz</mode></PowerLineFrequency>
        <Exposure><mode>auto</mode></Exposure>
        <DayNight><mode>$mode</mode><IrcutMode>ir</IrcutMode><Threshold>medium</Threshold></DayNight>
        <BLC><mode>auto</mode></BLC>
        <bdNight><mode>auto</mode></bdNight>
        </InputAdvanceCfg>
        </body>
    """.trimIndent() + Char(0)

    private fun ledSettings(light: String) = """
        <?xml version="1.0" encoding="UTF-8" ?>
        <body>
        <LedState version="1.1">
        <channelId>0</channelId>
        <ledVersion>2</ledVersion>
        <state>auto</state>
        <lightState>$light</lightState>
        </LedState>
        </body>
    """.trimIndent()

    @Test
    fun readsTheDayAndNightMode() {
        var mode = ""
        camera.on(Command.PICTURE_GET) { rawXml(pictureSettings(mode)) }
        val names = mapOf(
            "auto" to DayNightMode.AUTO,
            "color" to DayNightMode.COLOR,
            "blackAndWhite" to DayNightMode.BLACK_AND_WHITE,
            "somethingNew" to null,
        )
        session { client ->
            for ((name, expected) in names) {
                mode = name
                assertEquals(expected, client.dayNightMode())
            }
        }
        val request = camera.requests.first { it.command == Command.PICTURE_GET }
        assertEquals(0, request.extension?.int("channelId"))
    }

    @Test
    fun setsTheDayAndNightModeAndKeepsTheRestOfTheDocument() {
        // The start value is one that the client does not know, so each change is visible.
        camera.on(Command.PICTURE_GET) { rawXml(pictureSettings("somethingNew")) }
        camera.on(Command.PICTURE_SET) { status(200) }
        session { client -> for (mode in DayNightMode.entries) client.setDayNightMode(mode) }
        val sent = camera.requests.filter { it.command == Command.PICTURE_SET }
        val expected = listOf("auto", "color", "blackAndWhite")
        assertEquals(expected.size, sent.size)
        for ((mode, request) in expected.zip(sent)) {
            assertContentEquals(pictureSettings(mode).toByteArray(), request.document)
            assertEquals(0, request.extension?.int("channelId"))
        }
    }

    @Test
    fun readsTheStatusLight() {
        var light = ""
        camera.on(Command.LED_GET) { rawXml(ledSettings(light)) }
        session { client ->
            for ((name, expected) in mapOf("open" to true, "close" to false, "somethingNew" to null)) {
                light = name
                assertEquals(expected, client.statusLight())
            }
        }
        assertEquals(0, camera.requests.first { it.command == Command.LED_GET }.extension?.int("channelId"))
    }

    @Test
    fun setsTheStatusLightAndKeepsTheRestOfTheDocument() {
        camera.on(Command.LED_GET) { rawXml(ledSettings("somethingNew")) }
        camera.on(Command.LED_SET) { status(200) }
        session { client ->
            client.setStatusLight(true)
            client.setStatusLight(false)
        }
        val sent = camera.requests.filter { it.command == Command.LED_SET }
        assertEquals(2, sent.size)
        for ((light, request) in listOf("open", "close").zip(sent)) {
            assertContentEquals(ledSettings(light).toByteArray(), request.document)
            assertEquals(0, request.extension?.int("channelId"))
        }
    }

    @Test
    fun aCameraThatRefusesToReadTheSettingsHasNone() {
        camera.on(Command.PICTURE_GET) { status(400) }
        camera.on(Command.LED_GET) { status(400) }
        session { client ->
            assertEquals(null, client.dayNightMode())
            assertEquals(null, client.statusLight())
        }
    }

    @Test
    fun aRefusedChangeOfASettingIsAnError() {
        camera.on(Command.PICTURE_GET) { rawXml(pictureSettings("auto")) }
        camera.on(Command.PICTURE_SET) { status(401) }
        camera.on(Command.LED_GET) { rawXml(ledSettings("open")) }
        camera.on(Command.LED_SET) { status(401) }
        session { client ->
            assertFailsWith<BcStatusException> { client.setDayNightMode(DayNightMode.COLOR) }
            assertFailsWith<BcStatusException> { client.setStatusLight(false) }
        }
    }

    @Test
    fun aSettingThatTheCameraDoesNotHaveIsNotSent() {
        camera.on(Command.PICTURE_GET) { rawXml(ledSettings("open")) }
        session { client -> assertFailsWith<BcProtocolException> { client.setDayNightMode(DayNightMode.COLOR) } }
        assertEquals(listOf(Command.LOGIN, Command.PICTURE_GET, Command.LOGOUT), camera.commands())
    }

    @Test
    fun aCoverIsOneKeyFrameAndNeedsNoStop() {
        camera.on(Command.COVER) { request ->
            val cover = request.xml!!.find("CoverPreview")!!
            assertEquals("subStream", cover.string("streamType"))
            assertEquals(LocalDateTime.of(2026, 12, 22, 1, 0), cover.time("startTime"))
            status(200)
            media(MediaBytes.info())
            media(MediaBytes.video(key = true, micros = 1, data = keyFrame), encrypted = 1024)
            status(300)
        }
        session { client ->
            val records = client.cover(LocalDateTime.of(2026, 12, 22, 1, 0), StreamQuality.SUB).toList()
            assertContentEquals(keyFrame, assertIs<MediaRecord.Video>(records.last()).data)
            assertTrue(client.isOpen)
        }
        assertEquals(listOf(Command.LOGIN, Command.COVER, Command.LOGOUT), camera.commands())
    }

    @Test
    fun aCoverOfATimeWithoutARecordingIsEmpty() {
        camera.on(Command.COVER) { status(400) }
        session { client -> assertEquals(emptyList(), client.cover(LocalDateTime.of(2026, 12, 22, 1, 0), StreamQuality.SUB).toList()) }
    }

    @Test
    fun aFileWithoutAnIdPlaysWithTheSequenceOfOldFirmware() {
        camera.on(Command.PLAY_SEEK) { status(200) }
        camera.on(Command.FILE_DETAILS) { xml("FileInfoList") { node("FileInfo") { leaf("name", "011") } } }
        camera.on(Command.PLAY_START) {
            media(MediaBytes.info())
            status(300)
        }
        camera.on(Command.PLAY_STOP) { status(200) }
        val start = LocalDateTime.of(2026, 12, 22, 1, 0)
        // The search of old firmware gives only the name, so the client uses it as the id too.
        val recording = Recording(0, "011", "011", StreamQuality.SUB, start, start.plusMinutes(1), 1, setOf())
        session { client -> client.play(recording, from = start.plusSeconds(10), speed = 2).toList() }
        val details = camera.requests.single { it.command == Command.FILE_DETAILS }
        val play = camera.requests.single { it.command == Command.PLAY_START }
        assertEquals("011", details.xml!!.find("FileInfo")!!.string("name"))
        assertEquals(details.number, play.number)
        val sent = play.xml!!.find("FileInfo")!!
        assertEquals(null, sent.string("Id"))
        assertEquals(start, sent.time("startTime"))
        assertEquals(2, sent.int("playSpeed"))
        val expected = listOf(Command.LOGIN, Command.PLAY_SEEK, Command.FILE_DETAILS, Command.PLAY_START, Command.PLAY_STOP, Command.LOGOUT)
        assertEquals(expected, camera.commands())
    }

    @Test
    fun oldFirmwareThatRefusesTheFileDetailsGetsNoPlay() {
        camera.on(Command.PLAY_SEEK) { status(200) }
        camera.on(Command.FILE_DETAILS) { status(400) }
        val start = LocalDateTime.of(2026, 12, 22, 1, 0)
        val recording = Recording(0, "011", "011", StreamQuality.SUB, start, start.plusMinutes(1), 1, setOf())
        session { client -> assertFailsWith<BcStatusException> { client.play(recording).toList() } }
        assertFalse(Command.PLAY_START in camera.commands())
        assertFalse(Command.PLAY_STOP in camera.commands())
    }

    @Test
    fun turnSendsTheDirectionAndTheSpeedAndStopSendsNoSpeed() {
        camera.on(Command.PTZ_MOVE) { status(200) }
        session { client ->
            client.turn(PtzDirection.LEFT, speed = 8)
            client.stopTurn()
        }
        val (turn, stop) = camera.requests.filter { it.command == Command.PTZ_MOVE }.map { it.xml!!.find("PtzControl")!! }
        assertEquals("left", turn.string("command"))
        assertEquals(8, turn.int("speed"))
        assertEquals(0, turn.int("channelId"))
        assertEquals("stop", stop.string("command"))
        assertEquals(null, stop.int("speed"))
    }

    @Test
    fun aRefusedTurnThrows() {
        camera.on(Command.PTZ_MOVE) { status(400) }
        session { client -> assertFailsWith<BcStatusException> { client.turn(PtzDirection.UP) } }
    }

    @Test
    fun presetsListsOnlyThePositionsWithAName() {
        camera.on(Command.PTZ_PRESETS) {
            xml("PtzPreset") {
                leaf("channelId", 0)
                node("presetList") {
                    node("preset") { leaf("id", 1); leaf("name", "door") }
                    node("preset") { leaf("id", 2) }
                }
            }
        }
        session { client ->
            val presets = client.presets()
            assertEquals(listOf(1 to "door"), presets.map { it.id to it.name })
        }
    }

    @Test
    fun savedPositionsUseOneCommandWithThreeWords() {
        camera.on(Command.PTZ_PRESET) { status(200) }
        session { client ->
            val saved = client.savePreset(3, "door")
            client.goTo(saved)
            client.deletePreset(saved)
            assertFailsWith<IllegalArgumentException> { client.savePreset(64, "x") }
            assertFailsWith<IllegalArgumentException> { client.savePreset(1, " ") }
        }
        val sent = camera.requests.filter { it.command == Command.PTZ_PRESET }.map { it.xml!!.find("presetList")!!.find("preset")!! }
        assertEquals(listOf("setPos", "toPos", "delPos"), sent.map { it.string("command") })
        assertEquals(listOf(3, 3, 3), sent.map { it.int("id") })
        assertEquals(listOf("door", null, "door"), sent.map { it.string("name") })
    }

    @Test
    fun aRefusedSavedPositionThrowsAndANameIsEscaped() {
        var answers = 0
        camera.on(Command.PTZ_PRESET) { status(if (answers++ == 0) 200 else 400) }
        session { client ->
            client.savePreset(1, "a<b & c")
            assertFailsWith<BcStatusException> { client.goTo(PtzPreset(9, "x")) }
        }
        val first = camera.requests.first { it.command == Command.PTZ_PRESET }
        assertEquals("a<b & c", first.xml!!.find("preset")!!.string("name"))
    }

    @Test
    fun aCameraWithoutSavedPositionsGivesAnEmptyList() {
        camera.on(Command.PTZ_PRESETS) { xml("PtzPreset") { leaf("channelId", 0); node("presetList") {} } }
        session { client -> assertEquals(0, client.presets().size) }
    }

    @Test
    fun playSendsTheSpeed() {
        camera.on(Command.PLAY_SEEK) { status(200) }
        camera.on(Command.PLAY_START) {
            media(MediaBytes.info())
            status(300)
        }
        camera.on(Command.PLAY_STOP) { status(200) }
        val start = LocalDateTime.of(2026, 12, 22, 1, 0)
        val recording = Recording(0, "/mnt/sda/1.mp4", "011", StreamQuality.SUB, start, start.plusMinutes(1), 1, setOf())
        session { client ->
            client.play(recording, speed = 8).toList()
            assertFailsWith<IllegalArgumentException> { client.play(recording, speed = 3).toList() }
        }
        val sent = camera.requests.single { it.command == Command.PLAY_START }.xml!!.find("FileInfo")!!
        assertEquals(8, sent.int("playSpeed"))
    }

    @Test
    fun playSeeksFirstAndAcceptsTheSequenceNumberInTheHeader() {
        var sequence = 0
        camera.on(Command.PLAY_SEEK) { request ->
            val seek = request.xml!!.find("ReplaySeek")!!
            sequence = seek.int("seq")!!
            assertEquals(LocalDateTime.of(2026, 12, 22, 1, 0, 10), seek.time("seekTime"))
            status(200)
        }
        camera.on(Command.PLAY_START) {
            media(MediaBytes.info())
            media(MediaBytes.video(key = true, micros = 1, data = keyFrame), encrypted = 1024, flags = sequence)
            status(300)
        }
        camera.on(Command.PLAY_STOP) { status(200) }
        val start = LocalDateTime.of(2026, 12, 22, 1, 0)
        val recording = Recording(0, "/mnt/sda/1.mp4", "011", StreamQuality.SUB, start, start.plusMinutes(1), 1, setOf())
        session { client ->
            val records = client.play(recording, from = start.plusSeconds(10)).toList()
            assertContentEquals(keyFrame, assertIs<MediaRecord.Video>(records.last()).data)
        }
        val expected = listOf(Command.LOGIN, Command.PLAY_SEEK, Command.PLAY_START, Command.PLAY_STOP, Command.LOGOUT)
        assertEquals(expected, camera.commands())
    }

    /** A 60 s recording. The camera sends [seconds] of it and then nothing more, like the real one. */
    private fun playUntilSilence(seconds: Int, timeouts: BcTimeouts): List<MediaRecord> {
        camera.on(Command.PLAY_SEEK) { status(200) }
        camera.on(Command.PLAY_START) {
            media(MediaBytes.info())
            for (i in 0..seconds) media(MediaBytes.video(key = i == 0, micros = i * 1_000_000L, data = keyFrame))
        }
        camera.on(Command.PLAY_STOP) { status(200) }
        val start = LocalDateTime.of(2026, 12, 22, 1, 0)
        val recording = Recording(0, "/mnt/sda/1.mp4", "011", StreamQuality.SUB, start, start.plusMinutes(1), 1, setOf())
        var records = emptyList<MediaRecord>()
        session(timeouts) { records = it.play(recording).toList() }
        return records
    }

    @Test
    fun playEndsWhenTheCameraIsSilentAtTheEndOfTheRecording() {
        assertEquals(60, playUntilSilence(58, BcTimeouts(reply = 5_000, streamEnd = 200)).size)
        assertTrue(Command.PLAY_STOP in camera.commands())
    }

    @Test
    fun aPlaybackThatStallsInTheMiddleIsAnError() {
        assertFailsWith<BcTimeoutException> { playUntilSilence(20, BcTimeouts(reply = 600, streamEnd = 200)) }
        assertTrue(Command.PLAY_STOP in camera.commands())
    }

    private val from = LocalDateTime.of(2026, 12, 22, 11, 32, 41)

    @Test
    fun downloadReportsTheSizeAndEnds() {
        camera.on(Command.DOWNLOAD_START) {
            xml("FileInfoList") { node("FileInfo") { leaf("sizeL", 3257082); leaf("sizeH", 0); leaf("FileCount", 1) } }
            media(MediaBytes.info())
            // More messages than the reply buffer holds.
            repeat(500) { media(MediaBytes.video(key = false, micros = it.toLong(), data = ByteArray(50)), encrypted = 32) }
            status(300)
        }
        camera.on(Command.DOWNLOAD_STOP) { status(200) }
        session { client ->
            val events = client.download(from, from.plusMinutes(2), StreamQuality.SUB)
                .onEach { if (it is DownloadEvent.Started) delay(200) }
                .toList()
            assertEquals(3257082, assertIs<DownloadEvent.Started>(events.first()).sizeBytes)
            assertEquals(502, events.size)
            assertTrue(client.isOpen)
        }
        assertTrue(Command.DOWNLOAD_STOP in camera.commands())
    }

    @Test
    fun onlyTheMainStreamTurnsSupportSubOff() {
        camera.on(Command.DOWNLOAD_START) { status(300) }
        camera.on(Command.DOWNLOAD_STOP) { status(200) }
        session { client ->
            for (quality in StreamQuality.entries) client.download(from, from.plusMinutes(1), quality).toList()
        }
        val sent = camera.requests.filter { it.command == Command.DOWNLOAD_START }.map { it.xml!!.find("FileInfo")!! }
        assertEquals(
            listOf("mainStream" to 0, "externStream" to 1, "subStream" to 1),
            sent.map { it.string("streamType") to it.int("supportSub") },
        )
    }

    @Test
    fun aSessionStaysUsableAfterAStreamIsCancelled() {
        camera.on(Command.DOWNLOAD_START) {
            repeat(2000) { media(MediaBytes.video(key = false, micros = it.toLong(), data = ByteArray(500))) }
        }
        camera.on(Command.DOWNLOAD_STOP) { status(200) }
        camera.on(Command.RECORDING_DAYS) { xml("DayRecords") { } }
        session { client ->
            client.download(from, from.plusMinutes(2), StreamQuality.SUB).take(3).toList()
            assertEquals(emptySet(), client.recordingDays(YearMonth.of(2026, 12)))
        }
    }

    // Connection

    @Test
    fun aLostConnectionEndsARunningStream() {
        camera.on(Command.LIVE_START) {
            media(MediaBytes.info())
            hangUp()
        }
        session { client ->
            assertFailsWith<BcDisconnectedException> { client.live(StreamQuality.SUB).toList() }
            assertFalse(client.isOpen)
            assertFailsWith<BcDisconnectedException> { client.recordingDays(YearMonth.of(2026, 12)) }
        }
    }

    @Test
    fun aMissingReplyIsATimeoutAndTheSessionGoesOn() {
        camera.on(Command.RECORDING_DAYS) { }
        camera.on(Command.LIVE_START) { media(MediaBytes.info()) }
        camera.on(Command.LIVE_STOP) { status(200) }
        session(BcTimeouts(reply = 200)) { client ->
            assertFailsWith<BcTimeoutException> { client.recordingDays(YearMonth.of(2026, 12)) }
            assertIs<MediaRecord.StreamInfo>(client.live(StreamQuality.SUB).first())
        }
    }

    @Test
    fun anIdleSessionSendsKeepalives() {
        session(BcTimeouts(keepalive = 100, dead = 1_000)) { client ->
            delay(1_500)
            assertTrue(client.isOpen)
        }
        assertTrue(camera.commands().count { it == Command.KEEPALIVE } >= 3)
    }

    @Test
    fun aSilentCameraIsDetected() {
        camera.on(Command.KEEPALIVE) { }
        camera.on(Command.LIVE_START) { }
        session(BcTimeouts(reply = 10_000, keepalive = 100, dead = 500)) { client ->
            assertFailsWith<BcDisconnectedException> { client.live(StreamQuality.SUB).first() }
        }
    }

    @Test
    fun aSlowConsumerIsNotMistakenForASilentCamera() {
        camera.on(Command.DOWNLOAD_START) {
            repeat(300) { media(MediaBytes.video(key = false, micros = it.toLong(), data = ByteArray(50))) }
            status(300)
        }
        camera.on(Command.DOWNLOAD_STOP) { status(200) }
        session(BcTimeouts(keepalive = 100, dead = 400)) { client ->
            var seen = 0
            client.download(from, from.plusMinutes(1), StreamQuality.SUB).collect { if (seen++ == 0) delay(1_200) }
            assertEquals(300, seen)
        }
    }

    @Test
    fun parallelRequestsGetTheirOwnReplies() {
        camera.on(Command.RECORDING_DAYS) { request ->
            val month = request.xml!!.find("DayRecords")!!.time("startTime")!!.monthValue
            xml("DayRecords") { node("dayTypeList") { node("dayType") { leaf("index", month) } } }
        }
        session { client ->
            val results = (1..12).map { month ->
                with(kotlinx.coroutines.CoroutineScope(Dispatchers.Default)) {
                    async { client.recordingDays(YearMonth.of(2026, month)).single().dayOfMonth }
                }
            }.map { it.await() }
            assertEquals((2..13).toList(), results)
        }
    }
}
