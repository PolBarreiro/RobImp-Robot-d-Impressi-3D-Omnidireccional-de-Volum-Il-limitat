package com.polbarreiro.aicallanswer.call

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Answers "is this number one of mine?" for the second answering mode. */
class ContactsLookup(private val context: Context) {

    private val hasPermission: Boolean
        get() = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED

    /**
     * The contact's display name, or null when the number is unknown.
     *
     * PhoneLookup does the number normalisation for us, so "+34 600 11 22 33" still
     * matches a contact stored as "600112233".
     */
    suspend fun displayName(number: String): String? = withContext(Dispatchers.IO) {
        if (number.isBlank() || !hasPermission) return@withContext null

        val uri = Uri.withAppendedPath(
            ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
            Uri.encode(number),
        )
        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.onFailure { Log.w(TAG, "Contact lookup failed", it) }.getOrNull()
    }

    suspend fun isKnown(number: String): Boolean = displayName(number) != null

    private companion object {
        const val TAG = "ContactsLookup"
    }
}
