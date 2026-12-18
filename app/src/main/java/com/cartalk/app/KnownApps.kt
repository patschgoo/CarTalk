package com.cartalk.app

/** Well-known chat apps. Installed ones are listed first and ticked by default. */
object KnownApps {
    val packages: Map<String, String> = linkedMapOf(
        "com.whatsapp" to "WhatsApp",
        "com.whatsapp.w4b" to "WhatsApp Business",
        "org.telegram.messenger" to "Telegram",
        "org.telegram.messenger.web" to "Telegram",
        "org.thunderdog.challegram" to "Telegram X",
        "com.kakao.talk" to "KakaoTalk",
        "com.tencent.mm" to "WeChat",
        "jp.naver.line.android" to "LINE",
        "com.facebook.orca" to "Messenger",
        "com.instagram.android" to "Instagram",
        "org.thoughtcrime.securesms" to "Signal",
        "com.viber.voip" to "Viber",
        "com.google.android.apps.messaging" to "Google Messages",
        "com.samsung.android.messaging" to "Samsung Messages",
        "com.discord" to "Discord",
        "com.Slack" to "Slack",
        "com.microsoft.teams" to "Teams",
        "com.snapchat.android" to "Snapchat",
        "com.google.android.apps.dynamite" to "Google Chat",
        "ch.threema.app" to "Threema",
        "com.tencent.mobileqq" to "QQ",
        "com.zing.zalo" to "Zalo",
        "com.imo.android.imoim" to "imo",
        "com.skype.raider" to "Skype",
    )

    /** Ticked by default: personal chat apps only. Social and work apps (Instagram, Slack…) are opt-in. */
    val defaultSelected: Set<String> = setOf(
        "com.whatsapp", "com.whatsapp.w4b",
        "org.telegram.messenger", "org.telegram.messenger.web", "org.thunderdog.challegram",
        "com.kakao.talk", "com.tencent.mm", "jp.naver.line.android", "com.facebook.orca",
        "org.thoughtcrime.securesms", "com.viber.voip", "com.google.android.apps.messaging",
        "com.samsung.android.messaging", "ch.threema.app", "com.zing.zalo",
    )
}
