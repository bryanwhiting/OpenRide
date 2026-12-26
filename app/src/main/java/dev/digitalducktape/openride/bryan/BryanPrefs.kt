package dev.digitalducktape.openride.bryan

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Bryan's own settings, in a preferences file of their own so they never meet upstream's.
 */
class BryanPrefs(private val prefs: SharedPreferences) {
    private val _coachOn = MutableStateFlow(prefs.getBoolean(KEY_COACH_ON, true))

    /** Whether the time trial's coach talks: its cues, its flares and the glow round the screen. */
    val coachOn: StateFlow<Boolean> = _coachOn.asStateFlow()

    fun setCoachOn(on: Boolean) {
        _coachOn.value = on
        prefs.edit().putBoolean(KEY_COACH_ON, on).apply()
    }

    companion object {
        private const val KEY_COACH_ON = "trial_coach_on"

        @Volatile private var instance: BryanPrefs? = null

        fun get(context: Context): BryanPrefs = instance ?: synchronized(this) {
            instance ?: BryanPrefs(context.applicationContext.getSharedPreferences("bryan_prefs", Context.MODE_PRIVATE)).also { instance = it }
        }
    }
}
