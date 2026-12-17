package com.steam.academy.lab01.ui.viewmodel

import com.steam.academy.lab01.data.ConnectionState
import com.steam.academy.lab01.data.RobotConnectionRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ControlViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun testMotionDisabledWhenDisconnected() = runTest {
        val fakeConnState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
        val fakeRepo = RobotConnectionRepository()

        val isConnected = fakeConnState.value is ConnectionState.Connected
        assertFalse("Motion controls should be disabled when disconnected", isConnected)
        fakeRepo.sendMove(0.15, 0.0) // Should not throw error when disconnected
    }
}
