package com.example.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import com.example.model.DeviceContact
import com.example.model.VoiceprintProfile
import com.example.model.normalizePhoneNumber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext

class ContactsRepository(
    private val context: Context,
    private val protectedDao: ProtectedContactDao
) {
    private val systemContacts = MutableStateFlow<List<DeviceContact>>(emptyList())

    val mergedContacts: Flow<List<DeviceContact>> = combine(
        systemContacts,
        protectedDao.observeAll()
    ) { sysList, storedList ->
        val storedByKey = storedList.associateBy { it.contactKey }
        val storedByPhone = storedList.associateBy { it.normalizedPhone }
        val seenKeys = mutableSetOf<String>()
        val result = mutableListOf<DeviceContact>()

        for (sys in sysList) {
            val match = storedByKey[sys.contactKey] ?: storedByPhone[sys.normalizedPhone]
            if (match != null) {
                seenKeys.add(match.contactKey)
                val vp = VoiceprintProfile.fromJson(match.voiceprintJson)
                result.add(
                    sys.copy(
                        contactKey = match.contactKey,
                        isProtected = match.isProtected,
                        hasVoiceprint = vp != null,
                        enrolledAt = match.enrolledAt,
                        sampleDurationSec = match.sampleDurationSec,
                        voiceprint = vp
                    )
                )
            } else {
                result.add(sys)
            }
        }

        // Also include manually added or previously protected contacts not currently in system list
        for (stored in storedList) {
            if (stored.contactKey !in seenKeys) {
                val vp = VoiceprintProfile.fromJson(stored.voiceprintJson)
                result.add(
                    DeviceContact(
                        contactKey = stored.contactKey,
                        displayName = stored.displayName,
                        phoneNumber = stored.phoneNumber,
                        normalizedPhone = stored.normalizedPhone,
                        isProtected = stored.isProtected,
                        hasVoiceprint = vp != null,
                        enrolledAt = stored.enrolledAt,
                        sampleDurationSec = stored.sampleDurationSec,
                        voiceprint = vp
                    )
                )
            }
        }

        result.sortedWith(
            compareByDescending<DeviceContact> { it.hasVoiceprint }
                .thenByDescending { it.isProtected }
                .thenBy { it.displayName.lowercase() }
        )
    }

    fun hasContactsPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED
    }

    suspend fun refreshSystemContacts() = withContext(Dispatchers.IO) {
        if (!hasContactsPermission()) {
            systemContacts.value = emptyList()
            return@withContext
        }
        val collected = LinkedHashMap<String, DeviceContact>()
        try {
            val projection = arrayOf(
                ContactsContract.CommonDataKinds.Phone.LOOKUP_KEY,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            )
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                null,
                null,
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY} ASC"
            )?.use { cursor ->
                val keyIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.LOOKUP_KEY)
                val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY)
                val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (cursor.moveToNext()) {
                    val rawNumber = cursor.getString(numIdx)?.trim().orEmpty()
                    if (rawNumber.isBlank()) continue
                    val normalized = normalizePhoneNumber(rawNumber)
                    if (normalized.isBlank()) continue
                    val lookup = cursor.getString(keyIdx)?.takeIf { it.isNotBlank() } ?: "sys_$normalized"
                    val name = cursor.getString(nameIdx)?.trim().takeIf { !it.isNullOrBlank() } ?: rawNumber
                    if (!collected.containsKey(normalized)) {
                        collected[normalized] = DeviceContact(
                            contactKey = "${lookup}_$normalized",
                            displayName = name,
                            phoneNumber = rawNumber,
                            normalizedPhone = normalized
                        )
                    }
                }
            }
        } catch (_: Exception) {
            // Gracefully ignore restricted cursor errors
        }
        systemContacts.value = collected.values.toList()
    }

    suspend fun toggleProtection(contact: DeviceContact) {
        val existing = protectedDao.getByKey(contact.contactKey)
        if (existing != null) {
            protectedDao.upsert(existing.copy(isProtected = !existing.isProtected))
        } else {
            protectedDao.upsert(
                ProtectedContactEntity(
                    contactKey = contact.contactKey,
                    displayName = contact.displayName,
                    phoneNumber = contact.phoneNumber,
                    normalizedPhone = contact.normalizedPhone,
                    isProtected = true
                )
            )
        }
    }

    suspend fun addManualProtectedContact(displayName: String, phoneNumber: String): DeviceContact {
        val normalized = normalizePhoneNumber(phoneNumber)
        val key = "manual_${normalized}_${System.currentTimeMillis()}"
        val entity = ProtectedContactEntity(
            contactKey = key,
            displayName = displayName.trim(),
            phoneNumber = phoneNumber.trim(),
            normalizedPhone = normalized,
            isProtected = true
        )
        protectedDao.upsert(entity)
        return DeviceContact(
            contactKey = key,
            displayName = entity.displayName,
            phoneNumber = entity.phoneNumber,
            normalizedPhone = normalized,
            isProtected = true
        )
    }

    suspend fun saveVoiceprint(contact: DeviceContact, profile: VoiceprintProfile, durationSec: Int) {
        val existing = protectedDao.getByKey(contact.contactKey)
        protectedDao.upsert(
            ProtectedContactEntity(
                contactKey = contact.contactKey,
                displayName = existing?.displayName ?: contact.displayName,
                phoneNumber = existing?.phoneNumber ?: contact.phoneNumber,
                normalizedPhone = existing?.normalizedPhone ?: contact.normalizedPhone,
                isProtected = true,
                voiceprintJson = profile.toJson(),
                enrolledAt = System.currentTimeMillis(),
                sampleDurationSec = durationSec
            )
        )
    }

    suspend fun deleteVoiceprint(contactKey: String) {
        protectedDao.clearVoiceprint(contactKey)
    }

    suspend fun deleteAllVoiceData(callRecordDao: CallRecordDao) {
        protectedDao.clearAllVoiceprints()
        callRecordDao.deleteAll()
    }

    suspend fun findByPhoneNumber(phoneNumber: String): DeviceContact? {
        val normalized = normalizePhoneNumber(phoneNumber)
        if (normalized.isBlank()) return null
        val stored = protectedDao.findProtectedByNormalizedPhone(normalized)
        if (stored != null) {
            val vp = VoiceprintProfile.fromJson(stored.voiceprintJson)
            return DeviceContact(
                contactKey = stored.contactKey,
                displayName = stored.displayName,
                phoneNumber = stored.phoneNumber,
                normalizedPhone = stored.normalizedPhone,
                isProtected = stored.isProtected,
                hasVoiceprint = vp != null,
                enrolledAt = stored.enrolledAt,
                sampleDurationSec = stored.sampleDurationSec,
                voiceprint = vp
            )
        }
        systemContacts.value.firstOrNull { it.normalizedPhone == normalized }?.let { return it }
        val directName = lookupNameDirect(phoneNumber) ?: return null
        return DeviceContact(
            contactKey = "sys_$normalized",
            displayName = directName,
            phoneNumber = phoneNumber,
            normalizedPhone = normalized
        )
    }

    /** Asks Android's contact database directly, so names resolve even before the cached list is loaded. */
    private suspend fun lookupNameDirect(number: String): String? = withContext(Dispatchers.IO) {
        if (!hasContactsPermission() || number.isBlank()) return@withContext null
        try {
            val uri = android.net.Uri.withAppendedPath(
                ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                android.net.Uri.encode(number)
            )
            context.contentResolver.query(
                uri,
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { c ->
                if (c.moveToFirst()) c.getString(0)?.trim()?.takeIf { it.isNotBlank() } else null
            }
        } catch (_: Exception) {
            null
        }
    }
}
