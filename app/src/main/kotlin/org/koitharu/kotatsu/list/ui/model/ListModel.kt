package org.koitharu.kotatsu.list.ui.model

interface ListModel {

	override fun equals(other: Any?): Boolean

	fun areItemsTheSame(other: ListModel): Boolean

	fun getChangePayload(previousState: ListModel): Any? = null
}

internal data class MangaSlot(val id: Long) : ListModel {
	override fun areItemsTheSame(other: ListModel) = other is MangaSlot && other.id == id
}

internal val ListModel.rowId: Long?
	get() = when (this) {
		is MangaListModel -> id
		is MangaSlot -> id
		else -> null
	}
