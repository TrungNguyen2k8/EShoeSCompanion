package com.eshoes.companion.data

import android.content.Context
import android.content.SharedPreferences
import com.eshoes.companion.model.EmergencyContact
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.UUID

/**
 * Local SharedPreferences persistence for pre-registered SOS emergency contacts using
 * Android's built-in org.json serialization (zero extra dependencies).
 *
 * Automatically seeds two default emergency contacts on first launch so the SOS
 * dispatch workflow works immediately out of the box during live demonstrations.
 */
class EmergencyContactsRepository(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    init {
        ensureSeededDefaults()
    }

    @Synchronized
    fun getContacts(): List<EmergencyContact> {
        val rawJson = prefs.getString(KEY_CONTACTS_JSON, null) ?: return emptyList()
        return parseContacts(rawJson)
    }

    @Synchronized
    fun addContact(name: String, phoneNumber: String): List<EmergencyContact> {
        val trimmedName = name.trim()
        val trimmedPhone = phoneNumber.trim()
        if (trimmedName.isEmpty() || trimmedPhone.isEmpty()) {
            return getContacts()
        }

        val updated = getContacts().toMutableList()
        updated.add(
            EmergencyContact(
                id = UUID.randomUUID().toString(),
                name = trimmedName,
                phoneNumber = trimmedPhone
            )
        )
        saveContacts(updated)
        return updated
    }

    @Synchronized
    fun removeContact(id: String): List<EmergencyContact> {
        val updated = getContacts().filterNot { it.id == id }
        saveContacts(updated)
        return updated
    }

    private fun ensureSeededDefaults() {
        val initialized = prefs.getBoolean(KEY_INITIALIZED, false)
        if (!initialized) {
            saveContacts(DEFAULT_CONTACTS)
            prefs.edit().putBoolean(KEY_INITIALIZED, true).apply()
        }
    }

    private fun saveContacts(contacts: List<EmergencyContact>) {
        val jsonArray = JSONArray()
        for (contact in contacts) {
            val obj = JSONObject().apply {
                put(FIELD_ID, contact.id)
                put(FIELD_NAME, contact.name)
                put(FIELD_PHONE, contact.phoneNumber)
            }
            jsonArray.put(obj)
        }
        prefs.edit().putString(KEY_CONTACTS_JSON, jsonArray.toString()).apply()
    }

    private fun parseContacts(rawJson: String): List<EmergencyContact> {
        return try {
            val array = JSONArray(rawJson)
            buildList(array.length()) {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val id = obj.optString(FIELD_ID).trim()
                    val name = obj.optString(FIELD_NAME).trim()
                    val phone = obj.optString(FIELD_PHONE).trim()
                    if (id.isNotEmpty() && name.isNotEmpty() && phone.isNotEmpty()) {
                        add(EmergencyContact(id = id, name = name, phoneNumber = phone))
                    }
                }
            }
        } catch (_: JSONException) {
            emptyList()
        }
    }

    companion object {
        private const val PREFS_NAME = "eshoes_emergency_contacts_prefs"
        private const val KEY_CONTACTS_JSON = "emergency_contacts_json"
        private const val KEY_INITIALIZED = "emergency_contacts_seeded"

        private const val FIELD_ID = "id"
        private const val FIELD_NAME = "name"
        private const val FIELD_PHONE = "phoneNumber"

        val DEFAULT_CONTACTS: List<EmergencyContact> = listOf(
            EmergencyContact(
                id = "default_mom",
                name = "Mom",
                phoneNumber = "+1 (555) 010-2048"
            ),
            EmergencyContact(
                id = "default_emergency_1",
                name = "Emergency Contact 1",
                phoneNumber = "+1 (555) 019-9110"
            )
        )
    }
}
