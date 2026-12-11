package com.example.data.service

import com.example.data.model.UserProfile
import kotlinx.coroutines.flow.Flow

sealed interface AddressClaimResult {
    data class Success(
        val handle: String,
        val email: String,
        val profile: UserProfile
    ) : AddressClaimResult

    data class AlreadyTaken(
        val requestedHandle: String,
        val requestedEmail: String,
        val suggestions: List<String>
    ) : AddressClaimResult

    data class InvalidHandle(val reason: String) : AddressClaimResult
}

interface UserProfileService {
    fun observeUserProfile(userId: String): Flow<UserProfile?>

    suspend fun getUserProfile(userId: String): UserProfile?

    suspend fun ensureProfileAndAssignLumenAddress(
        userId: String,
        displayName: String? = null,
        contactEmail: String? = null
    ): UserProfile

    suspend fun updateDisplayName(userId: String, displayName: String): String

    suspend fun isHandleAvailable(rawHandleOrEmail: String, currentUserId: String): Boolean

    suspend fun suggestAvailableHandles(
        baseHandle: String,
        currentUserId: String,
        count: Int = 3
    ): List<String>

    suspend fun claimUniqueLumenAddress(
        userId: String,
        desiredHandleOrEmail: String
    ): AddressClaimResult
}
