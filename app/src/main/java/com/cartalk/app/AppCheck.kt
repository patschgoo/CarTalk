package com.cartalk.app

import android.content.Context
import android.content.pm.PackageManager

object AppCheck {
    private val packages = mapOf(
        Channel.WHATSAPP to listOf("com.whatsapp", "com.whatsapp.w4b"),
        Channel.TELEGRAM to listOf("org.telegram.messenger", "org.telegram.messenger.web", "org.thunderdog.challegram"),
    )

    /** The installed package for a chat app, or null. */
    fun installed(ctx: Context, channel: Channel): String? =
        packages[channel]?.firstOrNull {
            try {
                ctx.packageManager.getPackageInfo(it, 0); true
            } catch (e: PackageManager.NameNotFoundException) {
                false
            }
        }
}
