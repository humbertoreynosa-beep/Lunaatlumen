package com.example.data.service

import com.example.data.model.UserProfile
import com.example.domain.LumenDefaults
import com.google.firebase.Timestamp
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Date

class LocalUserProfileService(
    initialReservedHandles: Map<String, String> = DEFAULT_DEMO_HANDLES
) : UserProfileService {

    private val mutex = Mutex()
    private val profilesFlow = MutableStateFlow<Map<String, UserProfile>>(emptyMap())
    private val handleOwners = initialReservedHandles.toMutableMap()

    override fun observeUserProfile(userId: String): Flow<UserProfile?> =
        profilesFlow.map { it[userId] }

    override suspend fun getUserProfile(userId: String): UserProfile? =
        mutex.withLock { profilesFlow.value[userId] }

    override suspend fun ensureProfileAndAssignLumenAddress(
        userId: String,
        displayName: String?,
        contactEmail: String?
    ): UserProfile = mutex.withLock {
        val existing = profilesFlow.value[userId]
        if (existing != null && !existing.lumenHandle.isNullOrBlank() && !existing.lumenEmail.isNullOrBlank()) {
            return@withLock existing
        }

        val candidates = LumenDefaults.candidateHandles(displayName, contactEmail, userId)
        val chosenHandle = candidates.firstOrNull { candidate ->
            val owner = handleOwners[candidate]
            owner == null || owner == userId
        } ?: LumenDefaults.withHandleSuffix("local", (1000..9999).random().toString())

        handleOwners[chosenHandle] = userId
        val assignedEmail = "$chosenHandle@${LumenDefaults.LUMEN_DOMAIN}"
        val nowTs = Timestamp(Date(System.currentTimeMillis()))
        val profile = (existing ?: UserProfile(userId = userId, createdAt = nowTs)).copy(
            displayName = displayName?.trim()?.takeIf { it.isNotEmpty() } ?: existing?.displayName ?: "Local Preview",
            contactEmail = contactEmail?.trim()?.takeIf { it.isNotEmpty() } ?: existing?.contactEmail,
            lumenHandle = chosenHandle,
            lumenEmail = assignedEmail,
            updatedAt = nowTs
        )
        profilesFlow.value = profilesFlow.value + (userId to profile)
        profile
    }

    override suspend fun updateDisplayName(userId: String, displayName: String): String = mutex.withLock {
        val cleaned = displayName.trim().ifEmpty { "Local Preview" }.take(100)
        val nowTs = Timestamp(Date(System.currentTimeMillis()))
        val current = profilesFlow.value[userId] ?: UserProfile(userId = userId, createdAt = nowTs)
        profilesFlow.value = profilesFlow.value + (userId to current.copy(displayName = cleaned, updatedAt = nowTs))
        cleaned
    }

    override suspend fun isHandleAvailable(rawHandleOrEmail: String, currentUserId: String): Boolean =
        mutex.withLock {
            if (!isHandleInputValid(rawHandleOrEmail)) return@withLock false
            val handle = LumenDefaults.sanitizeMailHandle(rawHandleOrEmail)
            val owner = handleOwners[handle]
            owner == null || owner == currentUserId
        }

    override suspend fun suggestAvailableHandles(
        baseHandle: String,
        currentUserId: String,
        count: Int
    ): List<String> = mutex.withLock {
        suggestInternal(baseHandle, currentUserId, count)
    }

    override suspend fun claimUniqueLumenAddress(
        userId: String,
        desiredHandleOrEmail: String
    ): AddressClaimResult = mutex.withLock {
        val trimmed = desiredHandleOrEmail.trim()
        if (trimmed.isEmpty() || !LumenDefaults.hasHandleCharacters(trimmed)) {
            return@withLock AddressClaimResult.InvalidHandle(
                "Enter letters or numbers for your @${LumenDefaults.LUMEN_DOMAIN} handle."
            )
        }
        val strippedLength = trimmed.substringBefore('@')
            .lowercase()
            .replace(Regex("""[\s_]+"""), ".")
            .replace(Regex("""[^a-z0-9.-]"""), "")
            .replace(Regex("""\.{2,}"""), ".")
            .trim('.', '-')
            .length
        if (strippedLength < 2) {
            return@withLock AddressClaimResult.InvalidHandle("Handle must be at least 2 characters.")
        }

        val targetHandle = LumenDefaults.sanitizeMailHandle(trimmed)
        val targetEmail = "$targetHandle@${LumenDefaults.LUMEN_DOMAIN}"
        val existingOwner = handleOwners[targetHandle]
        if (existingOwner != null && existingOwner != userId) {
            return@withLock AddressClaimResult.AlreadyTaken(
                requestedHandle = targetHandle,
                requestedEmail = targetEmail,
                suggestions = suggestInternal(targetHandle, userId, count = 3)
            )
        }

        val current = profilesFlow.value[userId]
        val previousHandle = current?.lumenHandle
        if (previousHandle != null && previousHandle != targetHandle && handleOwners[previousHandle] == userId) {
            handleOwners.remove(previousHandle)
        }
        handleOwners[targetHandle] = userId

        val nowTs = Timestamp(Date(System.currentTimeMillis()))
        val updatedProfile = (current ?: UserProfile(userId = userId, createdAt = nowTs)).copy(
            lumenHandle = targetHandle,
            lumenEmail = targetEmail,
            updatedAt = nowTs
        )
        profilesFlow.value = profilesFlow.value + (userId to updatedProfile)
        AddressClaimResult.Success(targetHandle, targetEmail, updatedProfile)
    }

    private fun isHandleInputValid(rawHandleOrEmail: String): Boolean {
        val trimmed = rawHandleOrEmail.trim()
        if (trimmed.isEmpty() || !LumenDefaults.hasHandleCharacters(trimmed)) return false
        val localRaw = trimmed.substringBefore('@')
            .lowercase()
            .replace(Regex("""[\s_]+"""), ".")
            .replace(Regex("""[^a-z0-9.-]"""), "")
            .replace(Regex("""\.{2,}"""), ".")
            .trim('.', '-')
        return localRaw.length >= 2
    }

    private fun suggestInternal(baseHandle: String, currentUserId: String, count: Int): List<String> {
        val cleanBase = LumenDefaults.sanitizeMailHandle(baseHandle)
        val out = mutableListOf<String>()
        val suffixes = listOf("1", "2", "3", "pro", "hq") + List(6) { (100..999).random().toString() }
        for (suffix in suffixes.distinct()) {
            if (out.size >= count) break
            val candidate = LumenDefaults.withHandleSuffix(cleanBase, suffix)
            val owner = handleOwners[candidate]
            if (LumenDefaults.isValidMailHandle(candidate) && (owner == null || owner == currentUserId)) {
                out += "$candidate@${LumenDefaults.LUMEN_DOMAIN}"
            }
        }
        return out
    }

    private companion object {
        val DEFAULT_DEMO_HANDLES = mapOf(
            "ava" to "system_ava",
            "marco" to "system_marco",
            "team" to "system_team",
            "hello" to "system_hello"
        )
    }
}
