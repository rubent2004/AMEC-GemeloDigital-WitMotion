package com.steam.academy.lab01.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.steam.academy.lab01.AppContainer

class ViewModelFactory(private val container: AppContainer) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        return when {
            modelClass.isAssignableFrom(SettingsViewModel::class.java) -> {
                SettingsViewModel(
                    settingsRepository = container.settingsRepository,
                    robotConnectionRepository = container.robotConnectionRepository
                ) as T
            }
            modelClass.isAssignableFrom(ControlViewModel::class.java) -> {
                ControlViewModel(
                    settingsRepository = container.settingsRepository,
                    robotConnectionRepository = container.robotConnectionRepository
                ) as T
            }
            else -> throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
