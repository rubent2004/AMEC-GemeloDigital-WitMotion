package com.steam.academy.lab01

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner

class AMECApplication : Application() {
    lateinit var container: AppContainer

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)

        // Todo el proceso pasó a segundo plano: se cierra el WebSocket (código 1000) y
        // no se reintenta. Va aquí, una sola vez por proceso; en MainActivity.onCreate
        // se registraba de nuevo en cada recreación de la Activity (cada rotación) y
        // ningún observador se quitaba nunca.
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) {
                container.robotConnectionRepository.disconnect()
            }
        })
    }
}
