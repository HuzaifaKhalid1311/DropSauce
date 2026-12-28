// From Mihon (Apache License 2.0, see assets/licenses/mihon.txt), changed for DropSauce.
package tachiyomi.core.common.preference

interface PreferenceStore {
	fun getString(key: String, defaultValue: String = ""): Preference<String>
	fun getLong(key: String, defaultValue: Long = 0): Preference<Long>
	fun getInt(key: String, defaultValue: Int = 0): Preference<Int>
	fun getFloat(key: String, defaultValue: Float = 0f): Preference<Float>
	fun getBoolean(key: String, defaultValue: Boolean = false): Preference<Boolean>
	fun getStringSet(key: String, defaultValue: Set<String> = emptySet()): Preference<Set<String>>
	fun <T> getObjectFromString(
		key: String,
		defaultValue: T,
		serializer: (T) -> String,
		deserializer: (String) -> T,
	): Preference<T>
	fun <T> getObjectFromInt(
		key: String,
		defaultValue: T,
		serializer: (T) -> Int,
		deserializer: (Int) -> T,
	): Preference<T>
	fun getAll(): Map<String, *>
}

fun PreferenceStore.getLongArray(key: String, defaultValue: List<Long>): Preference<List<Long>> =
	getObjectFromString(
		key,
		defaultValue,
		serializer = { it.joinToString(",") },
		deserializer = { it.split(",").mapNotNull(String::toLongOrNull) },
	)

inline fun <reified T : Enum<T>> PreferenceStore.getEnum(key: String, defaultValue: T): Preference<T> =
	getObjectFromString(
		key,
		defaultValue,
		serializer = { it.name },
		deserializer = { runCatching { enumValueOf<T>(it) }.getOrDefault(defaultValue) },
	)
