package org.reolinklocal.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.reolinklocal.bc.BcClient
import org.reolinklocal.bc.BcException
import org.reolinklocal.bc.BcProtocolException
import org.reolinklocal.bc.BcStatusException
import org.reolinklocal.bc.BcTimeoutException
import org.reolinklocal.bc.CameraClock
import org.reolinklocal.bc.DayNightMode
import org.reolinklocal.bc.Storage
import java.time.Duration
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.abs

private class DeviceStatus(
    val clock: CameraClock?,
    val storage: List<Storage>?,
    val dayNight: DayNightMode?,
    val statusLight: Boolean?,
)

private val DayNightMode.label: Int
    get() = when (this) {
        DayNightMode.AUTO -> R.string.picture_auto
        DayNightMode.COLOR -> R.string.picture_color
        DayNightMode.BLACK_AND_WHITE -> R.string.picture_black_and_white
    }

private val CLOCK_TEXT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

/** A clock that differs less than this is shown as correct: the answer of the camera needs some time. */
private const val CLOCK_TOLERANCE = 2L

private suspend fun readStatus(client: BcClient): DeviceStatus {
    // A camera can refuse one of the requests. The other ones are still useful.
    suspend fun <T> orNull(read: suspend () -> T): T? = try {
        read()
    } catch (_: BcStatusException) {
        null
    } catch (_: BcProtocolException) {
        null
    }
    // A camera that gives no answer about a setting must not hide the clock and the storage.
    suspend fun <T> orSilent(read: suspend () -> T): T? = try {
        orNull(read)
    } catch (_: BcTimeoutException) {
        null
    }
    return DeviceStatus(
        orNull { client.clock() },
        orNull { client.storage() },
        orSilent { client.dayNightMode() },
        orSilent { client.statusLight() },
    )
}

/**
 * The clock, the storage and two settings of a camera. The clock matters because the list of recordings uses it, and
 * a camera without internet access cannot correct it by itself.
 */
@Composable
fun DevicePanel(camera: Camera) {
    val connection = (LocalContext.current.applicationContext as LocalApp).connections.of(camera)
    var status by remember(camera) { mutableStateOf<DeviceStatus?>(null) }
    var failed by remember(camera) { mutableStateOf(false) }
    var setProblem by remember(camera) { mutableStateOf<Int?>(null) }
    var changeProblem by remember(camera) { mutableStateOf<Int?>(null) }
    var isSetting by remember { mutableStateOf(false) }
    var reads by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    suspend fun refresh() {
        try {
            status = connection.use { readStatus(it) }
            failed = false
        } catch (_: BcException) {
            failed = true
        }
    }
    LaunchedEffect(camera, reads) { refresh() }

    // Sends one change, and then shows what the camera reports. The controls wait for both.
    fun change(send: suspend (BcClient) -> Unit) {
        if (isSetting) return
        isSetting = true
        changeProblem = null
        scope.launch {
            try {
                try {
                    connection.use(send)
                } catch (_: BcStatusException) {
                    changeProblem = R.string.setting_refused
                } catch (_: BcException) {
                    // The camera can have the change or not. The read below shows which.
                    changeProblem = R.string.device_unreachable
                }
                refresh()
            } finally {
                isSetting = false
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.device_title), style = MaterialTheme.typography.titleSmall)
        val known = status
        when {
            failed -> Text(stringResource(R.string.device_unreachable), color = MaterialTheme.colorScheme.error)
            known == null -> Text(stringResource(R.string.connecting))
            else -> {
                val clock = known.clock
                if (clock != null) {
                    val ahead = Duration.between(clock.readAt, clock.time).seconds
                    val difference = when {
                        abs(ahead) <= CLOCK_TOLERANCE -> stringResource(R.string.clock_right)
                        ahead > 0 -> stringResource(R.string.clock_ahead, lengthText(ahead))
                        else -> stringResource(R.string.clock_behind, lengthText(-ahead))
                    }
                    Text(stringResource(R.string.clock_line, clock.time.format(CLOCK_TEXT), difference))
                    OutlinedButton(
                        onClick = {
                            isSetting = true
                            setProblem = null
                            scope.launch {
                                try {
                                    // The camera has full seconds only.
                                    connection.use { it.setClock(LocalDateTime.now().plusNanos(500_000_000).withNano(0)) }
                                } catch (_: BcStatusException) {
                                    setProblem = R.string.clock_refused
                                } catch (_: BcException) {
                                    setProblem = R.string.device_unreachable
                                } finally {
                                    isSetting = false
                                    reads++
                                }
                            }
                        },
                        enabled = !isSetting,
                    ) { Text(stringResource(R.string.clock_set)) }
                    setProblem?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
                }
                val cards = known.storage
                when {
                    cards == null -> Unit
                    cards.isEmpty() -> Text(stringResource(R.string.storage_none))
                    else -> for (card in cards) {
                        Text(
                            when {
                                !card.isMounted || !card.isFormatted -> stringResource(R.string.storage_unusable)
                                else -> stringResource(R.string.storage_line, gigabytes(card.freeMegabytes), gigabytes(card.totalMegabytes))
                            },
                        )
                    }
                }
                known.dayNight?.let { current ->
                    PictureRow(current, enabled = !isSetting) { mode -> change { it.setDayNightMode(mode) } }
                }
                known.statusLight?.let { isOn ->
                    StatusLightRow(isOn, enabled = !isSetting) { on -> change { it.setStatusLight(on) } }
                }
                changeProblem?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

@Composable
private fun PictureRow(current: DayNightMode, enabled: Boolean, onSelect: (DayNightMode) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.picture))
        for (mode in DayNightMode.entries) {
            FilterChip(
                mode == current,
                onClick = { if (mode != current) onSelect(mode) },
                label = { Text(stringResource(mode.label)) },
                enabled = enabled,
            )
        }
    }
}

@Composable
private fun StatusLightRow(isOn: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(isOn, enabled = enabled, role = Role.Switch, onValueChange = onChange),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.status_light))
        // The whole row takes the tap.
        Switch(isOn, onCheckedChange = null, enabled = enabled)
    }
}

private fun gigabytes(megabytes: Long): String = "%.1f".format(megabytes / 1024.0)

/** For example "3 s", "4 min" or "2 h". */
@Composable
private fun lengthText(seconds: Long): String = when {
    seconds < 120 -> stringResource(R.string.length_seconds, seconds)
    seconds < 7200 -> stringResource(R.string.length_minutes, seconds / 60)
    else -> stringResource(R.string.length_hours, seconds / 3600)
}
