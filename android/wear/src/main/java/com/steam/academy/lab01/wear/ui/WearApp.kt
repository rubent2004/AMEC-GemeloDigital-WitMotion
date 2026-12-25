package com.steam.academy.lab01.wear.ui

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.CircularProgressIndicator
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import com.steam.academy.lab01.wear.WearViewModel
import com.steam.academy.lab01.wear.data.PhoneState
import com.steam.academy.lab01.wear.gesture.CalStep

@Composable
fun WearApp(vm: WearViewModel) {
    val phone by vm.phoneState.collectAsStateWithLifecycle()
    val calibrated by vm.calibrated.collectAsStateWithLifecycle()
    val calProgress by vm.calProgress.collectAsStateWithLifecycle()
    val angles by vm.angles.collectAsStateWithLifecycle()
    val armed by vm.armed.collectAsStateWithLifecycle()
    val linkLost by vm.linkLost.collectAsStateWithLifecycle()
    val opening by vm.opening.collectAsStateWithLifecycle()

    // El flujo de movimiento solo vive con la app abierta y la pantalla
    // encendida: al pausarse se desarma y el robot para.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.onResumed() }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { vm.onPaused() }

    Scaffold(timeText = { if (!armed) TimeText() }) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            when {
                !vm.sensorAvailable -> CenteredMessage(
                    title = "Sin sensor",
                    body = "Este reloj no tiene vector de rotacion, no se puede medir la postura de la mano.",
                )

                phone is PhoneState.Unknown -> CenteredProgress("Buscando el telefono")

                phone is PhoneState.NotInstalled -> CenteredMessage(
                    title = "Falta la app",
                    body = "Instale AMEC Gemelo Digital en el telefono emparejado.",
                    actionLabel = "Reintentar",
                    onAction = vm::refreshPhone,
                )

                phone is PhoneState.Asleep -> CenteredMessage(
                    title = "App cerrada",
                    body = "Abra AMEC en el telefono y conecte el robot.",
                    actionLabel = "Abrir en el telefono",
                    onAction = vm::openPhoneApp,
                    busy = opening,
                    busyLabel = "Abriendo...",
                )

                (phone as? PhoneState.Ready)?.robotConnected == false -> CenteredMessage(
                    title = "Robot sin conectar",
                    body = "El telefono no esta conectado al ESP32. Conecte desde la app del telefono.",
                    actionLabel = "Abrir en el telefono",
                    onAction = vm::openPhoneApp,
                    busy = opening,
                    busyLabel = "Abriendo...",
                )

                // El firmware rechaza los "move" en modo brazalete, y arranca
                // siempre ahi. Sin este aviso, armar no haria nada y el reloj
                // no diria por que.
                (phone as? PhoneState.Ready)?.braceletMode == true -> CenteredMessage(
                    title = "Modo brazalete",
                    body = "El robot solo obedece al brazalete. Pase a Manual en la app del telefono.",
                    actionLabel = "Abrir en el telefono",
                    onAction = vm::openPhoneApp,
                    busy = opening,
                    busyLabel = "Abriendo...",
                )

                calProgress != null && calProgress?.step != CalStep.DONE ->
                    CalibrationScreen(vm)

                !calibrated -> CalibrationInvite(vm)

                else -> DriveScreen(
                    vm = vm,
                    armed = armed,
                    linkLost = linkLost,
                    forwardDeg = angles.forward,
                    wristDeg = angles.wrist,
                    pointDeg = angles.point,
                )
            }
        }
    }
}

@Composable
private fun DriveScreen(
    vm: WearViewModel,
    armed: Boolean,
    linkLost: Boolean,
    forwardDeg: Double,
    wristDeg: Double,
    pointDeg: Double,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { vm.toggleArm() },
                    // La pulsacion larga desarma antes de calibrar: ver
                    // WearViewModel.calibrateNeutral().
                    onLongPress = { vm.calibrateNeutral() },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        BubbleLevel(
            forwardDeg = forwardDeg,
            wristDeg = wristDeg,
            pointDeg = pointDeg,
            deadzoneDeg = vm.deadzoneDeg,
            limitDeg = vm.limitDeg,
            armed = armed,
            modifier = Modifier.fillMaxSize().padding(26.dp),
        )

        Column(
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = when {
                    linkLost -> "Enlace perdido"
                    armed -> "ARMADO"
                    else -> "Toque para armar"
                },
                style = MaterialTheme.typography.caption2,
                color = when {
                    linkLost -> MaterialTheme.colors.error
                    armed -> MaterialTheme.colors.primary
                    else -> MaterialTheme.colors.onSurface.copy(alpha = 0.6f)
                },
            )
            if (!armed) {
                Text(
                    text = "Mantenga para calibrar",
                    style = MaterialTheme.typography.caption3,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.4f),
                )
            }
        }
    }
}

@Composable
private fun CalibrationScreen(vm: WearViewModel) {
    val progress by vm.calProgress.collectAsStateWithLifecycle()
    val p = progress ?: return
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(
            progress = p.fraction.toFloat(),
            modifier = Modifier.fillMaxSize().padding(12.dp),
        )
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(horizontal = 30.dp),
        ) {
            Text(
                text = p.message,
                style = MaterialTheme.typography.body2,
                textAlign = TextAlign.Center,
            )
            Button(onClick = vm::cancelCalibration) { Text("X") }
        }
    }
}

@Composable
private fun CalibrationInvite(vm: WearViewModel) {
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "Calibrar",
            style = MaterialTheme.typography.title3,
        )
        Text(
            text = "Ponga la mano en reposo y mantengala quieta un segundo.",
            style = MaterialTheme.typography.caption2,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f),
        )
        Chip(
            label = { Text("Solo neutro") },
            onClick = { vm.startCalibration(guided = false) },
            colors = ChipDefaults.primaryChipColors(),
            modifier = Modifier.fillMaxWidth(),
        )
        Chip(
            label = { Text("Guiada") },
            secondaryLabel = { Text("aprende los ejes") },
            onClick = { vm.startCalibration(guided = true) },
            colors = ChipDefaults.secondaryChipColors(),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun CenteredProgress(text: String) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CircularProgressIndicator()
        Text(text = text, style = MaterialTheme.typography.caption2)
    }
}

@Composable
private fun CenteredMessage(
    title: String,
    body: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    /** Mientras sea true el boton no responde: evita apilar lanzamientos. */
    busy: Boolean = false,
    busyLabel: String = "",
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text = title, style = MaterialTheme.typography.title3, textAlign = TextAlign.Center)
        Text(
            text = body,
            style = MaterialTheme.typography.caption2,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f),
        )
        if (actionLabel != null && onAction != null) {
            Chip(
                label = { Text(if (busy) busyLabel else actionLabel) },
                onClick = onAction,
                enabled = !busy,
                colors = ChipDefaults.primaryChipColors(),
                modifier = Modifier.fillMaxWidth(),
            )
            if (busy) {
                Text(
                    text = "La app del telefono puede tardar unos segundos",
                    style = MaterialTheme.typography.caption3,
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.5f),
                )
            }
        }
    }
}
