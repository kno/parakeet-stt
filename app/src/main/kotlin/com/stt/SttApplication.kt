package com.stt

import android.app.Application
import dagger.hilt.android.HiltAndroidApp

/**
 * Hilt application entry point (task T1 scaffolding).
 *
 * Triggers Hilt component generation at build time; real dependency graph
 * wiring arrives with tasks T3/T4.
 */
@HiltAndroidApp
class SttApplication : Application()
