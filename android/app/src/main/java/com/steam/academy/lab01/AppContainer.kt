package com.steam.academy.lab01

import android.content.Context
import com.steam.academy.lab01.data.RobotConnectionRepository
import com.steam.academy.lab01.data.SettingsRepository

class AppContainer(private val context: Context) {
    val settingsRepository: SettingsRepository by lazy {
        SettingsRepository(context)
    }

    val robotConnectionRepository: RobotConnectionRepository by lazy {
        RobotConnectionRepository()
    }
}
