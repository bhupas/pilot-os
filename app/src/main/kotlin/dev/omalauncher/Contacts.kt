package dev.omalauncher

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.util.Log

/** A contact with a phone number, as the bar lists it: call, message or WhatsApp them from there. */
data class Contact(
    val id: Long,
    val name: String,
    val number: String,
    /** The number's kind as the phone names it: "Mobile", "Work", or the contact's own label. */
    val kind: String,
)

/** Finds contacts for the bar and opens what their buttons do. Needs READ_CONTACTS; without it [search] finds nothing. */
object Contacts {
    private const val TAG = "contacts"
    private const val WHATSAPP = "com.whatsapp"

    fun granted(context: Context) = context.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    /**
     * Contacts whose name or number matches [query], best first as the phone ranks them,
     * one row per contact (its primary number, else the first). Blocks: call it off the main thread.
     */
    fun search(
        context: Context,
        query: String,
        limit: Int,
    ): List<Contact> {
        val q = query.trim()
        if (q.isEmpty() || !granted(context)) return emptyList()
        val uri = Uri.withAppendedPath(Phone.CONTENT_FILTER_URI, Uri.encode(q))
        val projection = arrayOf(Phone.CONTACT_ID, Phone.DISPLAY_NAME_PRIMARY, Phone.NUMBER, Phone.TYPE, Phone.LABEL, Phone.IS_SUPER_PRIMARY)
        val found = LinkedHashMap<Long, Contact>()
        runCatching {
            context.contentResolver.query(uri, projection, null, null, null)?.use { c ->
                while (c.moveToNext() && found.size < limit) {
                    val id = c.getLong(0)
                    val number = c.getString(2)?.takeIf { it.isNotBlank() } ?: continue
                    val primary = c.getInt(5) != 0
                    if (id in found && !primary) continue
                    val kind = Phone.getTypeLabel(context.resources, c.getInt(3), c.getString(4)).toString()
                    found[id] = Contact(id, c.getString(1) ?: number, number, kind)
                }
            }
        }.onFailure { Log.w(TAG, "cannot search contacts", it) }
        return found.values.toList()
    }

    /** The dialer with the number filled in: one more tap calls, so a mistyped search never dials. */
    fun call(
        context: Context,
        contact: Contact,
    ) = start(context, Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", contact.number, null)))

    fun message(
        context: Context,
        contact: Contact,
    ) = start(context, Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", contact.number, null)))

    /** WhatsApp's chat with the number, as its own share target opens it. */
    fun whatsApp(
        context: Context,
        contact: Contact,
    ) = start(context, Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", contact.number, null)).setPackage(WHATSAPP))

    /** The contact's card in the phone's contacts app. */
    fun open(
        context: Context,
        contact: Contact,
    ) = start(context, Intent(Intent.ACTION_VIEW, ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, contact.id)))

    private fun start(
        context: Context,
        intent: Intent,
    ) = runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure { Log.w(TAG, "cannot open $intent", it) }
        .isSuccess
}
