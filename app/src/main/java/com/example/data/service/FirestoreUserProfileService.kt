package com.example.data.service

import android.content.Context
import com.example.R
import com.example.data.firebase.OperationType
import com.example.data.firebase.handleFirestoreError
import com.example.data.model.LumenAddressClaim
import com.example.data.model.UserProfile
import com.example.data.model.UserWorkspace
import com.example.domain.LumenDefaults
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.util.UUID

class FirestoreUserProfileService(
    private val db: FirebaseFirestore
) : UserProfileService {

    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun userDocRef(userId: String) = db.collection(USERS_COLLECTION).document(userId)
    private fun addressDocRef(handle: String) = db.collection(ADDRESSES_COLLECTION).document(handle)

    override fun observeUserProfile(userId: String): Flow<UserProfile?> {
        val ref = userDocRef(userId)
        return ref.snapshots()
            .map { snapshot ->
                if (!snapshot.exists()) {
                    null
                } else {
                    snapshot.toObject(
                        UserProfile::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
            }
            .catch { error ->
                val fsErr = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (fsErr == null && error is CancellationException) throw error
                handleFirestoreError(error, OperationType.GET, ref.path)
                throw error
            }
    }

    override suspend fun getUserProfile(userId: String): UserProfile? {
        val ref = userDocRef(userId)
        return try {
            val snap = ref.get().await()
            if (!snap.exists()) null
            else snap.toObject(
                UserProfile::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, ref.path)
            throw e
        }
    }

    override suspend fun ensureProfileAndAssignLumenAddress(
        userId: String,
        displayName: String?,
        contactEmail: String?
    ): UserProfile {
        val userRef = userDocRef(userId)
        val cleanName = displayName?.trim()?.takeIf { it.isNotEmpty() }?.take(100)
        val cleanContact = contactEmail?.trim()?.takeIf { it.isNotEmpty() }?.take(254)
        val candidates = LumenDefaults.candidateHandles(cleanName, cleanContact, userId) +
            LumenDefaults.withHandleSuffix("lumen", UUID.randomUUID().toString().take(6))

        return try {
            db.runTransaction { tx ->
                // Step 1: Perform ALL reads before any writes (Firestore transaction invariant).
                val userSnap = tx.get(userRef)
                val existingHandle = userSnap.getString("lumenHandle")?.takeIf { it.isNotBlank() }
                val existingEmail = userSnap.getString("lumenEmail")?.takeIf { it.isNotBlank() }

                if (userSnap.exists() && existingHandle != null && existingEmail != null) {
                    val existingName = userSnap.getString("displayName")
                    val existingContact = userSnap.getString("contactEmail")
                    val updates = buildMap<String, Any> {
                        if (existingName.isNullOrBlank() && cleanName != null) {
                            put("displayName", cleanName)
                        }
                        if (existingContact.isNullOrBlank() && cleanContact != null) {
                            put("contactEmail", cleanContact)
                        }
                    }
                    if (updates.isNotEmpty()) {
                        tx.update(userRef, updates + ("updatedAt" to FieldValue.serverTimestamp()))
                    }
                    return@runTransaction UserProfile(
                        userId = userId,
                        seeded = userSnap.getBoolean("seeded") == true,
                        displayName = existingName ?: cleanName,
                        contactEmail = existingContact ?: cleanContact,
                        lumenHandle = existingHandle,
                        lumenEmail = existingEmail,
                        createdAt = userSnap.getTimestamp("createdAt"),
                        updatedAt = userSnap.getTimestamp("updatedAt")
                    )
                }

                var chosenHandle: String? = null
                var claimOwnedBySelf = false
                for (candidate in candidates) {
                    if (!LumenDefaults.isValidMailHandle(candidate)) continue
                    val claimSnap = tx.get(addressDocRef(candidate))
                    if (!claimSnap.exists()) {
                        chosenHandle = candidate
                        claimOwnedBySelf = false
                        break
                    } else if (claimSnap.getString("ownerUid") == userId) {
                        chosenHandle = candidate
                        claimOwnedBySelf = true
                        break
                    }
                }

                val assignedHandle = checkNotNull(chosenHandle) {
                    "Could not find an available @${LumenDefaults.LUMEN_DOMAIN} handle"
                }
                val assignedEmail = "$assignedHandle@${LumenDefaults.LUMEN_DOMAIN}"
                val claimRef = addressDocRef(assignedHandle)

                // Step 2: Atomic writes for both the unique handle registry & user profile doc.
                if (claimOwnedBySelf) {
                    tx.update(claimRef, mapOf("updatedAt" to FieldValue.serverTimestamp()))
                } else {
                    tx.set(
                        claimRef,
                        LumenAddressClaim(
                            handle = assignedHandle,
                            email = assignedEmail,
                            ownerUid = userId
                        ).toCreateMap()
                    )
                }

                val resolvedName = userSnap.getString("displayName")?.takeIf { it.isNotBlank() } ?: cleanName
                val resolvedContact = userSnap.getString("contactEmail")?.takeIf { it.isNotBlank() } ?: cleanContact
                val isSeeded = userSnap.exists() && userSnap.getBoolean("seeded") == true

                if (!userSnap.exists()) {
                    tx.set(
                        userRef,
                        UserWorkspace(
                            userId = userId,
                            seeded = false,
                            displayName = resolvedName,
                            contactEmail = resolvedContact,
                            lumenHandle = assignedHandle,
                            lumenEmail = assignedEmail
                        ).toCreateMap()
                    )
                } else {
                    val updateMap = buildMap<String, Any> {
                        put("lumenHandle", assignedHandle)
                        put("lumenEmail", assignedEmail)
                        if (resolvedName != null) put("displayName", resolvedName)
                        if (resolvedContact != null) put("contactEmail", resolvedContact)
                        put("updatedAt", FieldValue.serverTimestamp())
                    }
                    tx.update(userRef, updateMap)
                }

                UserProfile(
                    userId = userId,
                    seeded = isSeeded,
                    displayName = resolvedName,
                    contactEmail = resolvedContact,
                    lumenHandle = assignedHandle,
                    lumenEmail = assignedEmail
                )
            }.await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, userRef.path)
            throw e
        }
    }

    override suspend fun updateDisplayName(userId: String, displayName: String): String {
        val cleaned = displayName.trim().ifEmpty { "Workspace User" }.take(100)
        val ref = userDocRef(userId)
        try {
            ref.update(
                mapOf(
                    "displayName" to cleaned,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            return cleaned
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, ref.path)
            throw e
        }
    }

    override suspend fun isHandleAvailable(rawHandleOrEmail: String, currentUserId: String): Boolean {
        val validationError = validateHandleInput(rawHandleOrEmail)
        if (validationError != null) return false
        val handle = LumenDefaults.sanitizeMailHandle(rawHandleOrEmail)
        val ref = addressDocRef(handle)
        return try {
            val snap = ref.get().await()
            !snap.exists() || snap.getString("ownerUid") == currentUserId
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, ref.path)
            throw e
        }
    }

    override suspend fun suggestAvailableHandles(
        baseHandle: String,
        currentUserId: String,
        count: Int
    ): List<String> {
        val cleanBase = LumenDefaults.sanitizeMailHandle(baseHandle)
        val suggestions = mutableListOf<String>()
        val probeSuffixes = listOf("1", "2", "3", "pro", "hq") +
            List(6) { (100..999).random().toString() }

        for (suffix in probeSuffixes.distinct()) {
            if (suggestions.size >= count) break
            val candidate = LumenDefaults.withHandleSuffix(cleanBase, suffix)
            if (!LumenDefaults.isValidMailHandle(candidate)) continue
            val ref = addressDocRef(candidate)
            val available = try {
                val snap = ref.get().await()
                !snap.exists() || snap.getString("ownerUid") == currentUserId
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                handleFirestoreError(e, OperationType.GET, ref.path)
                false
            }
            if (available) {
                suggestions += "$candidate@${LumenDefaults.LUMEN_DOMAIN}"
            }
        }
        return suggestions
    }

    override suspend fun claimUniqueLumenAddress(
        userId: String,
        desiredHandleOrEmail: String
    ): AddressClaimResult {
        val validationError = validateHandleInput(desiredHandleOrEmail)
        if (validationError != null) {
            return AddressClaimResult.InvalidHandle(validationError)
        }

        val targetHandle = LumenDefaults.sanitizeMailHandle(desiredHandleOrEmail)
        val targetEmail = "$targetHandle@${LumenDefaults.LUMEN_DOMAIN}"
        val userRef = userDocRef(userId)
        val targetClaimRef = addressDocRef(targetHandle)

        val txResult = try {
            db.runTransaction { tx ->
                // All reads before any writes
                val userSnap = tx.get(userRef)
                val targetClaimSnap = tx.get(targetClaimRef)
                val previousHandle = userSnap.getString("lumenHandle")?.takeIf { it.isNotBlank() }
                val previousClaimRef = if (previousHandle != null && previousHandle != targetHandle) {
                    addressDocRef(previousHandle)
                } else null
                val previousClaimSnap = previousClaimRef?.let { tx.get(it) }

                if (targetClaimSnap.exists() && targetClaimSnap.getString("ownerUid") != userId) {
                    return@runTransaction null
                }

                // Atomic claim + profile link + release of old handle
                if (targetClaimSnap.exists()) {
                    tx.update(targetClaimRef, mapOf("updatedAt" to FieldValue.serverTimestamp()))
                } else {
                    tx.set(
                        targetClaimRef,
                        LumenAddressClaim(
                            handle = targetHandle,
                            email = targetEmail,
                            ownerUid = userId
                        ).toCreateMap()
                    )
                }

                val existingName = userSnap.getString("displayName")
                val existingContact = userSnap.getString("contactEmail")
                val isSeeded = userSnap.exists() && userSnap.getBoolean("seeded") == true

                if (!userSnap.exists()) {
                    tx.set(
                        userRef,
                        UserWorkspace(
                            userId = userId,
                            seeded = false,
                            displayName = existingName,
                            contactEmail = existingContact,
                            lumenHandle = targetHandle,
                            lumenEmail = targetEmail
                        ).toCreateMap()
                    )
                } else {
                    tx.update(
                        userRef,
                        mapOf(
                            "lumenHandle" to targetHandle,
                            "lumenEmail" to targetEmail,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                }

                if (previousClaimRef != null &&
                    previousClaimSnap != null &&
                    previousClaimSnap.exists() &&
                    previousClaimSnap.getString("ownerUid") == userId
                ) {
                    tx.delete(previousClaimRef)
                }

                UserProfile(
                    userId = userId,
                    seeded = isSeeded,
                    displayName = existingName,
                    contactEmail = existingContact,
                    lumenHandle = targetHandle,
                    lumenEmail = targetEmail
                )
            }.await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, targetClaimRef.path)
            throw e
        }

        return if (txResult != null) {
            AddressClaimResult.Success(
                handle = targetHandle,
                email = targetEmail,
                profile = txResult
            )
        } else {
            val suggestions = suggestAvailableHandles(targetHandle, userId, count = 3)
            AddressClaimResult.AlreadyTaken(
                requestedHandle = targetHandle,
                requestedEmail = targetEmail,
                suggestions = suggestions
            )
        }
    }

    private fun validateHandleInput(rawHandleOrEmail: String): String? {
        val trimmed = rawHandleOrEmail.trim()
        if (trimmed.isEmpty() || !LumenDefaults.hasHandleCharacters(trimmed)) {
            return "Enter letters or numbers for your @${LumenDefaults.LUMEN_DOMAIN} handle."
        }
        val localRaw = trimmed.substringBefore('@')
            .lowercase()
            .replace(Regex("""[\s_]+"""), ".")
            .replace(Regex("""[^a-z0-9.-]"""), "")
            .replace(Regex("""\.{2,}"""), ".")
            .trim('.', '-')
        if (localRaw.length < 2) {
            return "Handle must be at least 2 characters."
        }
        return null
    }

    private companion object {
        const val USERS_COLLECTION = "users"
        const val ADDRESSES_COLLECTION = "lumenAddresses"
    }
}
