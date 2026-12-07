package dev.omalauncher.widgets.runtime

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import dev.omalauncher.Contacts
import dev.omalauncher.widgets.lang.FALSE
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.Value
import dev.omalauncher.widgets.lang.bool
import dev.omalauncher.widgets.lang.Null

/**
 * `source c = android.calls` and calls(...), as far as this launcher may go: it reads no call log and places no call
 * itself (it doesn't hold those permissions), so `calls` stays empty, `granted` false, and a call opens the dialer
 * with the number in, one tap from calling. With leave to read the contacts, `contacts` lists them with their numbers.
 */
class PhoneCalls(
    private val context: Context,
) {
    /** Blocking: reads the contacts. */
    fun value(): Value {
        val contacts = Contacts.granted(context)
        val people = if (contacts) runCatching { people() }.getOrDefault(emptyList()) else emptyList()
        return Obj(
            mapOf(
                "granted" to FALSE,
                "log" to FALSE,
                "contactsGranted" to bool(contacts),
                "canCall" to FALSE,
                "voip" to FALSE,
                "calls" to Lst(emptyList()),
                "deleting" to Num(0.0),
                "contacts" to Lst(people),
            ),
        )
    }

    /** The dialer with [target]'s number in: the user presses call. */
    fun call(target: Value?) {
        val number = numberOf(target) ?: return
        start(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)))
    }

    /** A contact in the contacts app, or an offer to add a number it doesn't know. */
    fun contact(target: Value?) {
        val id = ((target as? Obj)?.fields?.get("contact") as? Str)?.v?.toLongOrNull()
        if (id != null) {
            start(Intent(Intent.ACTION_VIEW, ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, id)))
            return
        }
        val number = numberOf(target) ?: return
        start(Intent(ContactsContract.Intents.SHOW_OR_CREATE_CONTACT, Uri.fromParts("tel", number, null)))
    }

    private fun start(intent: Intent) = runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess

    private fun people(): List<Value> {
        val byId = LinkedHashMap<Long, Triple<String, Boolean, LinkedHashMap<String, String>>>()
        val projection =
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY,
                ContactsContract.CommonDataKinds.Phone.NUMBER,
                ContactsContract.CommonDataKinds.Phone.STARRED,
            )
        context.contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, projection, null, null, "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY} COLLATE LOCALIZED ASC")?.use { c ->
            while (c.moveToNext()) {
                val number = c.getString(2)?.trim()?.takeIf { n -> n.any(Char::isDigit) } ?: continue
                val (_, _, numbers) = byId.getOrPut(c.getLong(0)) { Triple(c.getString(1).orEmpty(), c.getInt(3) != 0, LinkedHashMap()) }
                numbers.putIfAbsent(numberKey(number), number)
            }
        }
        return byId.entries
            .filter { it.value.first.isNotBlank() }
            .sortedBy { !it.value.first.first().isLetter() }
            .take(MAX_CONTACTS)
            .map { (id, t) ->
                val numbers = t.third.values.toList()
                Obj(
                    mapOf(
                        "contact" to Str(id.toString()),
                        "name" to Str(t.first),
                        "numbers" to Lst(numbers.map(::Str)),
                        "dial" to Lst(numbers.map { Str(dialable(it)) }),
                        "starred" to bool(t.second),
                    ),
                )
            }
    }

    companion object {
        const val MAX_CONTACTS = 5000

        /** A number given as itself, or an entry of `contacts` (its first number). */
        fun numberOf(target: Value?): String? {
            val entry = target as? Obj
            val number =
                when {
                    entry == null -> target?.takeIf { it != Null }?.toString()
                    entry.fields["numbers"] is Lst -> (entry.fields["numbers"] as Lst).items.firstOrNull()?.toString()
                    else -> entry.fields["number"]?.takeIf { it != Null }?.toString()
                }
            return number?.trim()?.takeIf { n -> n.any(Char::isDigit) }
        }

        /** The last 8 digits: the same number written with or without a country code. */
        fun numberKey(number: String): String = number.filter(Char::isDigit).takeLast(8)

        /** A number as a dialer takes it: digits, * and #, an international one with its +. */
        fun dialable(number: String): String {
            val t = number.trim()
            val digits = t.filter { it.isDigit() || it == '*' || it == '#' }
            return when {
                t.startsWith("+") -> "+$digits"
                digits.startsWith("00") && digits.length > 6 -> "+" + digits.drop(2)
                else -> digits
            }
        }
    }
}

/**
 * `source m = android.sms` and sms(...), as far as this launcher may go: it reads and sends no texts itself (it
 * doesn't hold those permissions), so `available` and `granted` are false and `threads` empty, and a text opens the
 * messaging app with it filled in, for the user to send.
 */
class PhoneSms(
    private val context: Context,
) {
    fun value(): Value =
        Obj(
            mapOf(
                "available" to FALSE,
                "granted" to FALSE,
                "canSend" to FALSE,
                "contactsGranted" to bool(Contacts.granted(context)),
                "threads" to Lst(emptyList()),
                "messages" to Lst(emptyList()),
            ),
        )

    /** The messaging app on the conversation with [to], [text] filled in when there is one. */
    fun compose(
        to: Value?,
        text: Value?,
    ) {
        val address = addressOf(to) ?: return
        val intent = Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", address, null))
        text?.takeIf { it != Null }?.toString()?.takeIf { it.isNotBlank() }?.let { intent.putExtra("sms_body", it) }
        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    /** A number given as itself, or an entry with an `address` (a thread or a message). */
    private fun addressOf(target: Value?): String? {
        val entry = target as? Obj
        val address = if (entry == null) target?.takeIf { it != Null }?.toString() else entry.fields["address"]?.takeIf { it != Null }?.toString()
        return address?.trim()?.takeIf { it.isNotEmpty() } ?: PhoneCalls.numberOf(target)
    }
}
