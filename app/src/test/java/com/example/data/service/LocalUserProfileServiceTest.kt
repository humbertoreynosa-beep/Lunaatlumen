package com.example.data.service

import com.example.domain.LumenDefaults
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalUserProfileServiceTest {

    @Test
    fun sanitizeAndValidateHandle_producesRulesCompliantHandles() {
        val longRaw = "Very.Long.Workspace.Handle.Exceeding.Forty.Characters.Name"
        val sanitized = LumenDefaults.sanitizeMailHandle(longRaw)
        assertTrue(sanitized.length in 2..40)
        assertTrue(LumenDefaults.isValidMailHandle(sanitized))

        val oneChar = LumenDefaults.sanitizeMailHandle("x")
        assertTrue(LumenDefaults.isValidMailHandle(oneChar))

        val suffixed = LumenDefaults.withHandleSuffix(longRaw, "42")
        assertTrue(suffixed.length in 2..40)
        assertTrue(LumenDefaults.isValidMailHandle(suffixed))
    }

    @Test
    fun ensureAndClaimUniqueAddress_handlesCollisionsAndReleaseLocally() = runBlocking {
        val service = LocalUserProfileService(
            initialReservedHandles = mapOf("alex" to "other_user")
        )

        val autoProfile = service.ensureProfileAndAssignLumenAddress(
            userId = "user_a",
            displayName = "Alex",
            contactEmail = "alex@example.com"
        )
        assertNotEquals("alex", autoProfile.lumenHandle)
        assertEquals("alex.1@lumen.com", autoProfile.lumenEmail)

        assertFalse(service.isHandleAvailable("alex", "user_a"))
        val conflict = service.claimUniqueLumenAddress("user_a", "alex")
        assertTrue(conflict is AddressClaimResult.AlreadyTaken)
        val taken = conflict as AddressClaimResult.AlreadyTaken
        assertTrue(taken.suggestions.isNotEmpty())

        val invalid = service.claimUniqueLumenAddress("user_a", "!!!")
        assertTrue(invalid is AddressClaimResult.InvalidHandle)

        val swap = service.claimUniqueLumenAddress("user_a", "Alex Studio")
        assertTrue(swap is AddressClaimResult.Success)
        assertEquals("alex.studio@lumen.com", (swap as AddressClaimResult.Success).email)
        assertTrue(service.isHandleAvailable("alex.1", "user_b"))
    }
}
