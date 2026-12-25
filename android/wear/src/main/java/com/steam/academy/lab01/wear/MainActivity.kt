package com.steam.academy.lab01.wear

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.steam.academy.lab01.wear.ui.WearApp

/**
 * No se declara soporte de pantalla siempre encendida a proposito. Asi, cuando
 * la pantalla se apaga, la actividad se pausa, el flujo de inclinacion muere
 * solo y el robot para: el apagado de pantalla ES el hombre muerto.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val vm: WearViewModel = viewModel()

            // Mientras esta armado se mantiene la pantalla encendida, con tope
            // de 2 minutos (lo suelta el propio ViewModel). Inclinar la muneca
            // no cuenta como interaccion para el sistema, asi que sin esto la
            // pantalla se apagaria en mitad de una maniobra.
            LaunchedEffect(Unit) {
                vm.keepScreenOn.collect { keep ->
                    if (keep) {
                        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    } else {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    }
                }
            }

            WearApp(vm)
        }
    }
}
