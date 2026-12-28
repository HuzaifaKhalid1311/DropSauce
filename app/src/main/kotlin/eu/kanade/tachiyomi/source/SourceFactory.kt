// From Mihon (Apache License 2.0, see assets/licenses/mihon.txt), changed for DropSauce.
package eu.kanade.tachiyomi.source

interface SourceFactory {
	fun createSources(): List<Source>
}
