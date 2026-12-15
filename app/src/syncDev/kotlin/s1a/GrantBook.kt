package s1a

import android.content.SharedPreferences

/** Serialized by ProbeOwner. PREPARED and the PAKE budget are single-owner, grants are per SPKI. */
internal class GrantBook(private val prefs: SharedPreferences) {
    private val fields = listOf("pin", "sid", "role", "hash", "state", "preparedUntil", "preparedBoot")
    private fun clearPending() = prefs.edit().also { edit -> fields.forEach { edit.remove(it) } }
    fun promote() {
        if (prefs.getString("state", "") != "ACTIVE") return
        val pin = checkNotNull(prefs.getString("pin", null))
        val sid = checkNotNull(prefs.getString("sid", null))
        val hash = checkNotNull(prefs.getString("hash", null))
        val role = prefs.getInt("role", -1)
        check(role in 0..1 && pin.length == 64 && sid.length == 32 && hash.length == 64)
        check(clearPending().putString("grant.$pin", "$sid:$role:$hash").putString("selected", pin).commit())
    }
    fun peers() = prefs.all.keys.filter { it.startsWith("grant.") }.map { it.removePrefix("grant.") }.sorted()
    fun selected() = prefs.getString("selected", null)
    fun select(pin: String) {
        check(pin in peers())
        check(prefs.edit().putString("selected", pin).commit())
    }
    fun revoke(pin: String?) {
        val edit = clearPending()
        if (pin != null) {
            edit.remove("grant.$pin")
            if (selected() == pin) edit.remove("selected")
        }
        check(edit.commit())
    }
    fun grant(pin: String) = checkNotNull(prefs.getString("grant.$pin", null))
}
