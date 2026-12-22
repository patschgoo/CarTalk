package com.cartalk.app

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import androidx.core.content.ContextCompat

/** Opens chats with a message typed in, and starts calls. */
object ChatLauncher {

    /** Opens the chat with [text] already in the input box. The person taps Send in the chat app. */
    fun openChatWithText(ctx: Context, c: Contacts.Candidate, channel: Channel, text: String): Boolean {
        val encoded = Uri.encode(text)
        val intent = when (channel) {
            Channel.WHATSAPP -> {
                val pkg = AppCheck.installed(ctx, Channel.WHATSAPP) ?: return false
                val number = c.whatsappDigits ?: c.digits
                Intent(Intent.ACTION_VIEW, Uri.parse("https://api.whatsapp.com/send?phone=$number&text=$encoded")).setPackage(pkg)
            }
            Channel.TELEGRAM -> {
                val pkg = AppCheck.installed(ctx, Channel.TELEGRAM) ?: return false
                Intent(Intent.ACTION_VIEW, Uri.parse("tg://resolve?phone=${c.digits}&text=$encoded")).setPackage(pkg)
            }
            Channel.PHONE -> Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:+${c.digits}")).putExtra("sms_body", text)
        }
        val auto = willAutoSend(ctx, channel) && text.isNotBlank()
        if (auto) AutoSendService.arm(setOfNotNull(intent.`package`), text)
        val ok = start(ctx, intent)
        if (!ok && auto) AutoSendService.disarm()
        return ok
    }

    /** True if the optional auto-send helper will press Send for this app. */
    fun willAutoSend(ctx: Context, channel: Channel) =
        channel != Channel.PHONE && Prefs.autoSend(ctx) && AutoSendService.isEnabled(ctx)

    fun canCallDirectly(ctx: Context) =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED

    fun call(ctx: Context, c: Contacts.Candidate, channel: Channel): Boolean = when (channel) {
        Channel.PHONE -> {
            val action = if (canCallDirectly(ctx)) Intent.ACTION_CALL else Intent.ACTION_DIAL
            start(ctx, Intent(action, Uri.parse("tel:+${c.digits}")))
        }
        Channel.WHATSAPP -> appCall(ctx, c.whatsappCallRow, Contacts.WA_CALL_MIME, Channel.WHATSAPP)
            || openChatWithText(ctx, c, Channel.WHATSAPP, "")
        Channel.TELEGRAM -> appCall(ctx, c.telegramCallRow, Contacts.TG_CALL_MIME, Channel.TELEGRAM)
            || openChatWithText(ctx, c, Channel.TELEGRAM, "")
    }

    /** Starts a voice call through the chat app's own entry in the contacts app. */
    private fun appCall(ctx: Context, row: Long?, mime: String, channel: Channel): Boolean {
        if (row == null) return false
        val pkg = AppCheck.installed(ctx, channel) ?: return false
        val uri = Uri.withAppendedPath(ContactsContract.Data.CONTENT_URI, row.toString())
        return start(ctx, Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).setPackage(pkg))
    }

    private fun start(ctx: Context, intent: Intent): Boolean = try {
        ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (e: ActivityNotFoundException) {
        false
    } catch (e: SecurityException) {
        false
    }
}
