# CarTalk

An Android app that reads your chat messages out loud while you drive and lets you answer by voice, without leaving Google Maps.

## What it does

- **On/off whenever you want:** the switch in the app, a **CarTalk tile** in the swipe-down Quick Settings panel, or **Turn off** on its notification.
- **Pick your apps:** WhatsApp and Telegram first, plus KakaoTalk, WeChat, LINE, Messenger, Signal, Viber and more. Installed chat apps are ticked automatically. An optional switch also reads any other chat app it notices.
- **Reads new messages aloud:** "Anna on WhatsApp says: …". Music and navigation get quieter while it talks. Korean, Chinese, Japanese, Russian and other scripts are read with a matching voice when your phone has one.
- **Big floating mic button** appears on top of Maps after a message. Tap it, speak your answer, and CarTalk reads it back and sends it after a short countdown (Cancel stops it). Drag the button wherever it doesn't cover the map.
- The reply panel sits at the bottom of the screen so the map stays visible.

Replies are sent as dictated text through the chat app's own Reply button. WhatsApp and Telegram don't let other apps send voice messages, so for a real voice note use **Open chat**.

## Install

1. On your Android phone, open the latest build: **Releases → "CarTalk latest build" → CarTalk.apk**.
2. Open the downloaded file and allow installing from this source.
3. Open CarTalk and tap **Allow** on each setup row.
   - On Android 13 and newer, the notification access screen may say the setting is *restricted*. Go to **App info → ⋮ (top right) → Allow restricted settings**, then try again.
4. Tap **Add** next to the quick on/off button to put the CarTalk tile in your pull-down menu.

Every push to GitHub builds a new APK (see the Actions tab).

## Signing

The release signing key is **not** in this repository. CI reads it from two Actions secrets, `CARTALK_KEYSTORE_B64` (the keystore, base64) and `CARTALK_KEYSTORE_PASSWORD`, and publishes the signed APK as the **latest-build** release. Without those secrets, CI publishes a **test-build** release signed with a throwaway key; uninstall the old app before installing one of those.

## Privacy

CarTalk has no internet permission and never writes messages to storage. Messages stay in memory for a few minutes so you can reply. Login and verification codes are never read aloud, the lock screen shows no message text, and replies need an unlocked phone. Dictation uses the phone's offline recognizer when one is available.

## Build yourself

```
./gradlew assembleRelease
```

Needs JDK 17 and the Android SDK (compileSdk 35).
