// From Mihon (Apache License 2.0, see assets/licenses/mihon.txt), changed for DropSauce.
package tachiyomi.core.common.preference

enum class TriState {
	DISABLED,
	ENABLED_IS,
	ENABLED_NOT,
	;

	fun next(): TriState = when (this) {
		DISABLED -> ENABLED_IS
		ENABLED_IS -> ENABLED_NOT
		ENABLED_NOT -> DISABLED
	}
}
