package org.reolinklocal.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsRun
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Pets
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.reolinklocal.bc.BcLoginException
import org.reolinklocal.bc.BcStatusException

/**
 * Why a camera recorded, or what it detects now. The order is the importance: the first one of a recording gives
 * the most information.
 *
 * [wire] is the name in the protocol. The colors are fixed, because they must differ from each other on the timeline.
 */
enum class Trigger(val wire: String, val label: Int, val icon: ImageVector, val color: Color) {
    VISITOR("visitor", R.string.trigger_visitor, Icons.Filled.NotificationsActive, Color(0xFFE573C7)),
    PERSON("people", R.string.trigger_person, Icons.Filled.Person, Color(0xFFFFB74D)),
    VEHICLE("vehicle", R.string.trigger_vehicle, Icons.Filled.DirectionsCar, Color(0xFF64B5F6)),
    ANIMAL("dog_cat", R.string.trigger_animal, Icons.Filled.Pets, Color(0xFF81C784)),
    PACKAGE("package", R.string.trigger_package, Icons.Filled.Inventory2, Color(0xFFBCAAA4)),
    FACE("face", R.string.trigger_face, Icons.Filled.Face, Color(0xFFFFF176)),
    MOTION("md", R.string.trigger_motion, Icons.AutoMirrored.Filled.DirectionsRun, Color(0xFFB39DDB)),
    SCHEDULE("sched", R.string.trigger_schedule, Icons.Filled.Schedule, Color(0xFF90A4AE)),
}

/** The known triggers among the protocol names, the most important one first. */
fun triggersOf(names: Set<String>): List<Trigger> = Trigger.entries.filter { it.wire in names }

/** The protocol names that have no [Trigger], for example `crossline`. */
fun unknownTriggers(names: Set<String>): List<String> = names.filter { name -> Trigger.entries.none { it.wire == name } }

@Composable
fun TriggerIcons(triggers: List<Trigger>, modifier: Modifier = Modifier, size: Dp = 18.dp) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (trigger in triggers) {
            Icon(trigger.icon, stringResource(trigger.label), Modifier.size(size), tint = trigger.color)
        }
    }
}

/**
 * What the camera detects now, as icons on top of its live picture. It shows nothing while nothing happens.
 *
 * The camera sends its state by itself, so this needs no stream and changes no setting.
 */
@Composable
fun AlarmBadges(camera: Camera, modifier: Modifier = Modifier) {
    val connection = (LocalContext.current.applicationContext as LocalApp).connections.of(camera)
    var alarms by remember(connection) { mutableStateOf(emptySet<String>()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(connection) {
        // Only while the screen shows, the same as the live picture. A hidden app must not keep the sessions open.
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val retry = RetryDelay()
            while (true) {
                try {
                    connection.use { client ->
                        client.alarms().collect {
                            retry.reset()
                            alarms = it
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: BcLoginException) {
                    // The live picture shows the refusal and waits for the user. Never repeat a login here.
                    return@repeatOnLifecycle
                } catch (_: BcStatusException) {
                    // The camera does not send its state.
                    return@repeatOnLifecycle
                } catch (_: Exception) {
                    // No connection. The live picture shows that, and connects again.
                    currentCoroutineContext().ensureActive()
                } finally {
                    alarms = emptySet()
                }
                retry.await()
            }
        }
    }
    val shown = triggersOf(alarms).filter { it != Trigger.SCHEDULE }
    if (shown.isEmpty()) return
    TriggerIcons(
        shown,
        modifier.padding(6.dp).background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(6.dp)).padding(4.dp),
        size = 20.dp,
    )
}
