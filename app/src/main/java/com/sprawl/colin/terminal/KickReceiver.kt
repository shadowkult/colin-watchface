package com.sprawl.colin.terminal

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * BROADCAST RECEIVER FOR EXTERNAL SOMATIC INTENTS
 * ==============================================================================
 * Listens for:
 * - 'com.sprawl.colin.KICK': Fires an immediate LRA haptic pulse
 * - 'com.sprawl.colin.MESSAGE': Triggers the distinctive double message chime
 * ==============================================================================
 */
class KickReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val haptic = HapticEngine(context)
        when (intent.action) {
            "com.sprawl.colin.KICK" -> {
                val ms = intent.getLongExtra("duration_ms", 250L)
                haptic.kick(ms)
            }
            "com.sprawl.colin.MESSAGE" -> {
                haptic.messageAlert()
            }
        }
    }
}
