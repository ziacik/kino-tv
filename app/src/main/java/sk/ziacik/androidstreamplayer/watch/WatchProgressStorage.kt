package sk.ziacik.androidstreamplayer.watch

import android.content.Context
import androidx.core.content.edit

class SharedPreferencesWatchProgressStorage(context: Context) : WatchProgressStorage {
	private val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

	override fun load(): List<WatchProgressEntry> = WatchProgressJson.decode(
		preferences.getString(KEY_ENTRIES, null) ?: "[]",
	)

	override fun save(entries: List<WatchProgressEntry>) {
		preferences.edit {
			putString(KEY_ENTRIES, WatchProgressJson.encode(entries))
		}
	}

	override fun saveDurably(entries: List<WatchProgressEntry>) {
		preferences.edit(commit = true) {
			putString(KEY_ENTRIES, WatchProgressJson.encode(entries))
		}
	}

	private companion object {
		const val PREFERENCES_NAME = "watch_progress"
		const val KEY_ENTRIES = "entries"
	}
}
