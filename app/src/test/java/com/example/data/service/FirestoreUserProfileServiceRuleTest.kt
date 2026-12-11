package com.example.data.service

import com.example.base.FirestoreEmulatorTestBase
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class FirestoreUserProfileServiceRuleTest : FirestoreEmulatorTestBase() {

    @Test
    fun ensureProfileAndAssignLumenAddress_twoUsersSameDisplayName_assignsGloballyUniqueAddresses() = runBlocking {
        val tag = UUID.randomUUID().toString().replace("-", "").take(6)
        val baseHandle = "lumen.$tag"

        val aliceUid = signInTestUser("alice.$tag@example.com")
        val aliceService = FirestoreUserProfileService(firestore)

        val aliceProfile = withTimeout(DEFAULT_TIMEOUT_MS) {
            aliceService.ensureProfileAndAssignLumenAddress(
                userId = aliceUid,
                displayName = baseHandle,
                contactEmail = "$baseHandle@gmail.com"
            )
        }
        assertEquals(baseHandle, aliceProfile.lumenHandle)
        assertEquals("$baseHandle@lumen.com", aliceProfile.lumenEmail)

        // Second user signs in with colliding preferred seed -> automatically resolves to a distinct unique address
        val bobUid = signInTestUser("bob.$tag@example.com")
        val bobService = FirestoreUserProfileService(firestore)

        val bobProfile = withTimeout(DEFAULT_TIMEOUT_MS) {
            bobService.ensureProfileAndAssignLumenAddress(
                userId = bobUid,
                displayName = baseHandle,
                contactEmail = "$baseHandle@gmail.com"
            )
        }
        assertNotEquals(aliceProfile.lumenHandle, bobProfile.lumenHandle)
        assertNotEquals(aliceProfile.lumenEmail, bobProfile.lumenEmail)
        assertTrue(bobProfile.lumenHandle!!.startsWith(baseHandle))
        assertTrue(bobProfile.lumenEmail!!.endsWith("@lumen.com"))

        // Verify Bob's realtime profile snapshot stream emits the assigned address
        val observedBob = withTimeout(FLOW_TIMEOUT_MS) {
            bobService.observeUserProfile(bobUid).first { it?.lumenEmail == bobProfile.lumenEmail }
        }
        assertEquals(bobProfile.lumenEmail, observedBob?.lumenEmail)
    }

    @Test
    fun claimUniqueLumenAddress_collisionReturnsSuggestionsAndSwapReleasesOldHandle() = runBlocking {
        val tag = UUID.randomUUID().toString().replace("-", "").take(6)
        val desired = "studio.$tag"
        val upgraded = "studio.pro.$tag"

        val aliceUid = signInTestUser("alice.swap.$tag@example.com")
        val aliceService = FirestoreUserProfileService(firestore)
        withTimeout(DEFAULT_TIMEOUT_MS) {
            aliceService.ensureProfileAndAssignLumenAddress(aliceUid, "Alice $tag", null)
        }
        val aliceClaim = withTimeout(DEFAULT_TIMEOUT_MS) {
            aliceService.claimUniqueLumenAddress(aliceUid, desired)
        }
        assertTrue(aliceClaim is AddressClaimResult.Success)
        assertEquals("$desired@lumen.com", (aliceClaim as AddressClaimResult.Success).email)

        // Bob tries to claim the exact same handle -> receives AlreadyTaken with available suggestions
        val bobUid = signInTestUser("bob.swap.$tag@example.com")
        val bobService = FirestoreUserProfileService(firestore)
        withTimeout(DEFAULT_TIMEOUT_MS) {
            bobService.ensureProfileAndAssignLumenAddress(bobUid, "Bob $tag", null)
        }
        val bobConflict = withTimeout(DEFAULT_TIMEOUT_MS) {
            bobService.claimUniqueLumenAddress(bobUid, "$desired@lumen.com")
        }
        assertTrue(bobConflict is AddressClaimResult.AlreadyTaken)
        val taken = bobConflict as AddressClaimResult.AlreadyTaken
        assertEquals("$desired@lumen.com", taken.requestedEmail)
        assertTrue(taken.suggestions.isNotEmpty())
        assertTrue(taken.suggestions.all { it.endsWith("@lumen.com") && it != "$desired@lumen.com" })

        // Alice switches back to her auth session and upgrades to a new handle, releasing 'desired'
        signInTestUser("alice.swap.$tag@example.com")
        val aliceSwap = withTimeout(DEFAULT_TIMEOUT_MS) {
            aliceService.claimUniqueLumenAddress(aliceUid, upgraded)
        }
        assertTrue(aliceSwap is AddressClaimResult.Success)

        // Bob checks availability and claims the newly released handle under Bob's session
        signInTestUser("bob.swap.$tag@example.com")
        val nowAvailable = withTimeout(DEFAULT_TIMEOUT_MS) {
            bobService.isHandleAvailable(desired, bobUid)
        }
        assertTrue(nowAvailable)

        val bobRetry = withTimeout(DEFAULT_TIMEOUT_MS) {
            bobService.claimUniqueLumenAddress(bobUid, desired)
        }
        assertTrue(bobRetry is AddressClaimResult.Success)
        assertEquals("$desired@lumen.com", (bobRetry as AddressClaimResult.Success).email)
    }

    @Test
    fun updateDisplayName_andSecurityBounds_blocksUnauthorizedMutations() = runBlocking {
        val tag = UUID.randomUUID().toString().replace("-", "").take(6)
        val aliceHandle = "owner.$tag"
        val aliceUid = signInTestUser("alice.sec.$tag@example.com")
        val aliceService = FirestoreUserProfileService(firestore)

        withTimeout(DEFAULT_TIMEOUT_MS) {
            aliceService.ensureProfileAndAssignLumenAddress(aliceUid, "Alice Old", "alice@gmail.com")
            aliceService.claimUniqueLumenAddress(aliceUid, aliceHandle)
            val savedName = aliceService.updateDisplayName(aliceUid, "Alice Updated")
            assertEquals("Alice Updated", savedName)
        }

        // Bob cannot read or modify Alice's profile or spoof Alice's claim
        val bobUid = signInTestUser("bob.sec.$tag@example.com")
        val bobService = FirestoreUserProfileService(firestore)
        assertFalse(withTimeout(DEFAULT_TIMEOUT_MS) { bobService.isHandleAvailable(aliceHandle, bobUid) })

        var readErr: Throwable? = null
        try {
            withTimeout(DEFAULT_TIMEOUT_MS) {
                bobService.getUserProfile(aliceUid)
            }
        } catch (t: Throwable) {
            readErr = t
        }
        assertEquals(FirebaseFirestoreException.Code.PERMISSION_DENIED, readErr?.unwrapFirestoreException()?.code)

        var overwriteErr: Throwable? = null
        try {
            withTimeout(DEFAULT_TIMEOUT_MS) {
                firestore.collection("lumenAddresses").document(aliceHandle)
                    .set(
                        mapOf(
                            "handle" to aliceHandle,
                            "email" to "$aliceHandle@lumen.com",
                            "ownerUid" to bobUid,
                            "createdAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                    .await()
            }
        } catch (t: Throwable) {
            overwriteErr = t
        }
        assertEquals(FirebaseFirestoreException.Code.PERMISSION_DENIED, overwriteErr?.unwrapFirestoreException()?.code)

        // Unauthenticated caller fails with PERMISSION_DENIED
        auth.signOut()
        var unauthErr: Throwable? = null
        try {
            withTimeout(DEFAULT_TIMEOUT_MS) {
                bobService.isHandleAvailable(aliceHandle, bobUid)
            }
        } catch (t: Throwable) {
            unauthErr = t
        }
        assertEquals(FirebaseFirestoreException.Code.PERMISSION_DENIED, unauthErr?.unwrapFirestoreException()?.code)
    }

    private companion object {
        const val DEFAULT_TIMEOUT_MS = 6000L
        const val FLOW_TIMEOUT_MS = 4000L
    }
}
