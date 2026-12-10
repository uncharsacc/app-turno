package cl.miturno.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.LocalDate

class ProfileRepository {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun getCurrentProfile(): Profile? = withContext(Dispatchers.IO) {
        val userId = SupabaseClient.currentUserId ?: return@withContext null
        val raw = SupabaseClient.get(
            table = "profiles",
            query = "user_id=eq.$userId"
        )
        json.decodeFromString<List<Profile>>(raw).firstOrNull()
    }

    suspend fun updateProfile(
        name: String? = null,
        nickname: String? = null,
        showNicknameToFriends: Boolean? = null,
        shiftPattern: String? = null,
        startDate: LocalDate? = null
    ): Profile? = withContext(Dispatchers.IO) {
        val userId = SupabaseClient.currentUserId ?: return@withContext null
        val updates = buildJsonObject {
            name?.let { put("name", it) }
            nickname?.let { put("nickname", it) }
            showNicknameToFriends?.let { put("show_nickname_to_friends", it) }
            shiftPattern?.let { put("shift_pattern", it) }
            startDate?.let { put("start_date", it.toString()) }
        }
        if (updates.isEmpty()) return@withContext null
        val raw = SupabaseClient.patch(
            table = "profiles",
            query = "user_id=eq.$userId",
            jsonBody = updates.toString()
        )
        json.decodeFromString<List<Profile>>(raw).firstOrNull()
    }

    suspend fun regenerateReferralCode(): Profile? = withContext(Dispatchers.IO) {
        val userId = SupabaseClient.currentUserId ?: return@withContext null
        try {
            val raw = SupabaseClient.post(
                table = "rpc/generate_referral_code",
                jsonBody = "{}"
            )
            val newCode = json.decodeFromString<String>(raw)
            val raw2 = SupabaseClient.patch(
                table = "profiles",
                query = "user_id=eq.$userId",
                jsonBody = buildJsonObject { put("referral_code", newCode) }.toString()
            )
            json.decodeFromString<List<Profile>>(raw2).firstOrNull()
        } catch (e: Exception) {
            null
        }
    }

    suspend fun findProfileByReferralCode(code: String): Profile? = withContext(Dispatchers.IO) {
        val normalizedCode = code.uppercase()

        // Código maestro temporal para testing - devuelve Profile en memoria sin insertar en Supabase
        if (normalizedCode == "PRUEBA01") {
            return@withContext Profile(
                id = "00000000-0000-0000-0000-000000000000",
                user_id = "00000000-0000-0000-0000-000000000000",
                name = "Usuario Prueba",
                shift_pattern = "9x3",
                start_date = LocalDate.now().toString(),
                referral_code = "PRUEBA01"
            )
        }

        // Búsqueda normal
        val raw = SupabaseClient.get(
            table = "profiles",
            query = "referral_code=eq.$normalizedCode"
        )
        json.decodeFromString<List<Profile>>(raw).firstOrNull()
    }

    suspend fun ensureCurrentProfile(): Profile? = withContext(Dispatchers.IO) {
        val userId = SupabaseClient.currentUserId ?: return@withContext null
        getCurrentProfile()?.let { return@withContext it }
        try {
            val raw = SupabaseClient.post(
                table = "profiles",
                jsonBody = buildJsonObject {
                    put("user_id", userId)
                    put("name", "") // Si viene del signup, el trigger de Supabase ya llenó name desde raw_user_meta_data
                    put("shift_pattern", "9x3")
                    put("start_date", LocalDate.now().toString())
                }.toString()
            )
            json.decodeFromString<List<Profile>>(raw).firstOrNull()
        } catch (e: Exception) {
            null
        }
    }
}

class AuthRepository {
    suspend fun signInWithEmail(email: String, password: String): Boolean = withContext(Dispatchers.IO) {
        SupabaseClient.signIn(email, password)
    }

    suspend fun signUpWithEmail(email: String, password: String, fullName: String = ""): Boolean = withContext(Dispatchers.IO) {
        SupabaseClient.signUp(email, password, fullName)
    }

    suspend fun signInAnonymously(): Boolean = withContext(Dispatchers.IO) {
        SupabaseClient.signInAnonymously()
    }

    suspend fun signOut(): Boolean = withContext(Dispatchers.IO) {
        SupabaseClient.signOut()
        true
    }

    val currentUserId: String?
        get() = SupabaseClient.currentUserId

    val currentUser: String?
        get() = SupabaseClient.currentUserId
}

class FriendshipRepository {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun sendRequest(friendProfileId: String): Friendship? = withContext(Dispatchers.IO) {
        val myProfile = ProfileRepository().getCurrentProfile() ?: return@withContext null
        val raw = SupabaseClient.post(
            table = "friendships",
            jsonBody = buildJsonObject {
                put("requester_id", myProfile.id)
                put("addressee_id", friendProfileId)
                put("status", "pending")
            }.toString()
        )
        json.decodeFromString<List<Friendship>>(raw).firstOrNull()
    }

    suspend fun getPendingRequests(): List<Friendship> = withContext(Dispatchers.IO) {
        val myProfile = ProfileRepository().getCurrentProfile() ?: return@withContext emptyList()
        val raw = SupabaseClient.get(
            table = "friendships",
            query = "addressee_id=eq.${myProfile.id}&status=eq.pending"
        )
        json.decodeFromString<List<Friendship>>(raw)
    }

    suspend fun getSentRequests(): List<Friendship> = withContext(Dispatchers.IO) {
        val myProfile = ProfileRepository().getCurrentProfile() ?: return@withContext emptyList()
        val raw = SupabaseClient.get(
            table = "friendships",
            query = "requester_id=eq.${myProfile.id}"
        )
        json.decodeFromString<List<Friendship>>(raw)
    }

    suspend fun acceptRequest(friendshipId: String): Friendship? = withContext(Dispatchers.IO) {
        val myProfile = ProfileRepository().getCurrentProfile() ?: return@withContext null
        val raw = SupabaseClient.patch(
            table = "friendships",
            query = "id=eq.$friendshipId&addressee_id=eq.${myProfile.id}",
            jsonBody = buildJsonObject { put("status", "accepted") }.toString()
        )
        json.decodeFromString<List<Friendship>>(raw).firstOrNull()
    }

    suspend fun declineRequest(friendshipId: String): Friendship? = withContext(Dispatchers.IO) {
        val myProfile = ProfileRepository().getCurrentProfile() ?: return@withContext null
        val raw = SupabaseClient.patch(
            table = "friendships",
            query = "id=eq.$friendshipId&addressee_id=eq.${myProfile.id}",
            jsonBody = buildJsonObject { put("status", "declined") }.toString()
        )
        json.decodeFromString<List<Friendship>>(raw).firstOrNull()
    }

    suspend fun getAcceptedFriends(): List<AcceptedFriend> = withContext(Dispatchers.IO) {
        val myProfile = ProfileRepository().getCurrentProfile() ?: return@withContext emptyList()
        val raw = SupabaseClient.get(
            table = "accepted_friends",
            query = "my_profile_id=eq.${myProfile.id}"
        )
        json.decodeFromString<List<AcceptedFriend>>(raw)
    }

    // Fetch friend's full profile to get nickname and show_nickname_to_friends
    suspend fun getFriendProfile(friendProfileId: String): Profile? = withContext(Dispatchers.IO) {
        val raw = SupabaseClient.get(
            table = "profiles",
            query = "id=eq.$friendProfileId"
        )
        json.decodeFromString<List<Profile>>(raw).firstOrNull()
    }
}