package cl.miturno.app

import java.time.LocalDate
import kotlinx.serialization.Serializable

@Serializable
data class Profile(
    val id: String = "",
    val user_id: String = "",
    val name: String = "",
    val nickname: String = "",
    val show_nickname_to_friends: Boolean = true,
    val shift_pattern: String = "9x3",
    val start_date: String = "", // ISO format: yyyy-MM-dd
    val referral_code: String = "",
    val created_at: String = "",
    val updated_at: String = ""
) {
    fun toLocalStartDate(): LocalDate = LocalDate.parse(start_date)
    fun workDays() = shift_pattern.substringBefore("x").toIntOrNull() ?: 9
    fun restDays() = shift_pattern.substringAfter("x").toIntOrNull() ?: 3
}

@Serializable
data class Friendship(
    val id: String = "",
    val requester_id: String = "",
    val addressee_id: String = "",
    val status: String = "pending", // pending, accepted, declined, blocked
    val created_at: String = "",
    val updated_at: String = ""
)

@Serializable
data class AcceptedFriend(
    val friendship_id: String = "",
    val my_profile_id: String = "",
    val friend_profile_id: String = "",
    val friend_name: String = "",
    val friend_nickname: String = "",
    val friend_show_nickname_to_friends: Boolean = true,
    val friend_shift: String = "",
    val friend_start_date: String = "",
    val friend_referral_code: String = ""
) {
    fun friendWorkDays() = friend_shift.substringBefore("x").toIntOrNull() ?: 9
    fun friendRestDays() = friend_shift.substringAfter("x").toIntOrNull() ?: 3
    fun friendStartDate(): LocalDate = LocalDate.parse(friend_start_date)

    fun getDisplayName(): String {
        if (friend_show_nickname_to_friends && friend_nickname.isNotBlank()) {
            return friend_nickname
        }
        return friend_name
    }
}