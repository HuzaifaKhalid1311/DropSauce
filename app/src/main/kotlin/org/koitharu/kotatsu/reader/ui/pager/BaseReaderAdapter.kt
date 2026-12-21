package org.koitharu.kotatsu.reader.ui.pager

import android.view.ViewGroup
import androidx.recyclerview.widget.AsyncListDiffer
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import org.koitharu.kotatsu.core.exceptions.resolve.ExceptionResolver
import org.koitharu.kotatsu.core.os.NetworkState
import org.koitharu.kotatsu.core.util.ext.resetTransformations
import org.koitharu.kotatsu.reader.domain.PageLoader
import org.koitharu.kotatsu.reader.ui.config.ReaderSettings
import kotlin.coroutines.resume

@Suppress("LeakingThis")
abstract class BaseReaderAdapter<H : BasePageHolder<*>>(
	private val loader: PageLoader,
	private val readerSettingsProducer: ReaderSettings.Producer,
	private val networkState: NetworkState,
	private val exceptionResolver: ExceptionResolver,
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

	private val differ = AsyncListDiffer(this, DiffCallback())

	/** The pages as the reader gave them, without the second halves of split wide pages or chapter breaks. */
	private var sourceItems: List<ReaderPage> = emptyList()
	private val splitPages = HashSet<ReaderPage>()
	private var pendingCommit: CancellableContinuation<Unit>? = null
	private var pendingRealign = false

	/** The split page shown whole: its other half leaves the pager meanwhile, so paging skips it. */
	var wholePage: ReaderPage? = null
		private set

	/** Right-to-left lists put a split page's second half before it, so it reads next. */
	protected open val isReversed: Boolean
		get() = false

	/** Double-page layouts pair items two per spread, so chapter breaks align to even spread boundaries. */
	protected open val isDoublePage: Boolean
		get() = false

	/** Webtoon uses a compact vertical chapter break instead of a full-screen blank page. */
	protected open val isCompactBreak: Boolean
		get() = false

	var isChapterBlankPageEnabled: Boolean = readerSettingsProducer.value.isChapterBlankPageEnabled
		set(value) {
			if (field != value) {
				field = value
				if (sourceItems.isNotEmpty()) {
					submitItems()
				}
			}
		}

	var chapterInfoProvider: ((Long) -> ChapterBreakChapterInfo?)? = null

	val hasItems: Boolean
		get() = itemCount != 0

	val sourceItemCount: Int
		get() = sourceItems.size

	/** A page finished loading, so whether it's split may have changed. */
	var onPageShown: (() -> Unit)? = null
	var onSpreadChanged: (() -> Unit)? = null

	init {
		stateRestorationPolicy = StateRestorationPolicy.PREVENT
	}

	final override fun getItemViewType(position: Int): Int = when (differ.currentList[position]) {
		is ReaderItem.Page -> VIEW_TYPE_PAGE
		is ReaderItem.ChapterBreak -> VIEW_TYPE_CHAPTER_BREAK
	}

	override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
		when (val item = differ.currentList[position]) {
			is ReaderItem.Page -> @Suppress("UNCHECKED_CAST") (holder as H).bind(item.page)
			is ReaderItem.ChapterBreak -> (holder as ChapterBreakHolder).bind(item, chapterInfoProvider)
		}
	}

	override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
		if (holder is BasePageHolder<*>) {
			holder.onRecycled()
			holder.itemView.resetTransformations()
		}
		super.onViewRecycled(holder)
	}

	override fun onViewAttachedToWindow(holder: RecyclerView.ViewHolder) {
		super.onViewAttachedToWindow(holder)
		if (holder is BasePageHolder<*>) {
			holder.onAttachedToWindow()
		}
	}

	override fun onViewDetachedFromWindow(holder: RecyclerView.ViewHolder) {
		if (holder is BasePageHolder<*>) {
			holder.onDetachedFromWindow()
		}
		super.onViewDetachedFromWindow(holder)
	}

	open fun getItem(position: Int): ReaderPage = checkNotNull(getItemOrNull(position)) {
		"Adapter item at $position is not a page"
	}

	open fun getItemOrNull(position: Int): ReaderPage? =
		(differ.currentList.getOrNull(position) as? ReaderItem.Page)?.page

	fun isBlankPage(position: Int): Boolean =
		differ.currentList.getOrNull(position) is ReaderItem.ChapterBreak

	/** Returns the page at [position], or the nearest anchor page when [position] is a chapter break. */
	fun getNearestPageOrNull(position: Int): ReaderPage? = when (val item = differ.currentList.getOrNull(position)) {
		is ReaderItem.Page -> item.page
		is ReaderItem.ChapterBreak -> sourceItems.getOrNull(item.anchorSourceIndex)
		null -> null
	}

	final override fun getItemCount() = differ.currentList.size

	final override fun onCreateViewHolder(
		parent: ViewGroup,
		viewType: Int,
	): RecyclerView.ViewHolder = when (viewType) {
		VIEW_TYPE_CHAPTER_BREAK -> ChapterBreakHolder.create(parent, readerSettingsProducer, isCompactBreak)
		else -> onCreateViewHolder(parent, loader, readerSettingsProducer, networkState, exceptionResolver)
	}

	suspend fun setItems(items: List<ReaderPage>) = suspendCancellableCoroutine<Unit> { cont ->
		sourceItems = items
		pendingCommit?.cancel()
		pendingCommit = cont
		pendingRealign = false
		submitItems()
	}

	// A split detected during a list diff supersedes that diff. Resume the original
	// setItems waiter when the replacement commits, too, and keep any pending realign.
	private fun submitItems(realign: Boolean = false) {
		if (realign) pendingRealign = true
		differ.submitList(buildAdapterItems(sourceItems)) {
			val waiter = pendingCommit
			pendingCommit = null
			val shouldRealign = pendingRealign
			pendingRealign = false
			if (waiter != null && waiter.isActive) waiter.resume(Unit)
			if (shouldRealign) onSpreadChanged?.invoke()
		}
	}

	/** Rebinds visible chapter break holders (e.g. after reader background changes). */
	fun refreshChapterBreaks() {
		differ.currentList.forEachIndexed { index, item ->
			if (item is ReaderItem.ChapterBreak) {
				notifyItemChanged(index)
			}
		}
	}

	/** A wide page turned out to be split: add the pager item for its second half (the Mihon way). */
	fun onPageSplit(page: ReaderPage) {
		if (splitPages.add(page)) {
			submitItems(realign = true)
		}
	}

	fun setWholePage(page: ReaderPage?) {
		if (wholePage != page) {
			wholePage = page
			if (splitPages.isNotEmpty()) submitItems()
		}
	}

	/** Manual splitting: pages left behind go back to being one whole item. */
	fun retainSplit(page: ReaderPage?) {
		if (splitPages.retainAll { it == page }) {
			submitItems()
		}
	}

	fun clearSplits() {
		if (splitPages.isNotEmpty()) {
			splitPages.clear()
			wholePage = null
			submitItems()
		}
	}

	fun toSourcePosition(position: Int): Int {
		return toSourcePositionOrNull(position) ?: position.coerceIn(0, (sourceItems.lastIndex).coerceAtLeast(0))
	}

	/** Maps an adapter position to its index in [sourceItems], or null if [position] is a chapter break. */
	fun toSourcePositionOrNull(position: Int): Int? {
		val page = getItemOrNull(position)?.copy(isSecondHalf = false) ?: return null
		return sourceItems.indexOf(page).takeIf { it >= 0 }
	}

	/** Maps a visible adapter index range to the spanned source page range, ignoring chapter breaks. */
	fun toSourcePositionRange(firstPosition: Int, lastPosition: Int): IntRange? {
		if (firstPosition > lastPosition || differ.currentList.isEmpty()) return null
		val start = firstPosition.coerceAtLeast(0)
		val end = lastPosition.coerceAtMost(differ.currentList.lastIndex)
		var minSrc = Int.MAX_VALUE
		var maxSrc = Int.MIN_VALUE
		for (i in start..end) {
			val src = toSourcePositionOrNull(i) ?: continue
			if (src < minSrc) minSrc = src
			if (src > maxSrc) maxSrc = src
		}
		return if (minSrc <= maxSrc) minSrc..maxSrc else null
	}

	fun toAdapterPosition(sourcePosition: Int): Int {
		val page = sourceItems.getOrNull(sourcePosition) ?: return sourcePosition
		val list = differ.currentList
		// A page shown whole from its second half has only that item left.
		return list.indexOfFirst { it is ReaderItem.Page && it.page == page }.takeIf { it >= 0 }
			?: list.indexOfFirst { it is ReaderItem.Page && it.page == page.copy(isSecondHalf = true) }.takeIf { it >= 0 }
			?: sourcePosition
	}

	private fun buildAdapterItems(items: List<ReaderPage>): List<ReaderItem> = buildReaderItems(
		items = items,
		splitPages = splitPages,
		wholePage = wholePage,
		isReversed = isReversed,
		isDoublePage = isDoublePage,
		insertChapterBreaks = isChapterBlankPageEnabled,
	)

	protected abstract fun onCreateViewHolder(
		parent: ViewGroup,
		loader: PageLoader,
		readerSettingsProducer: ReaderSettings.Producer,
		networkState: NetworkState,
		exceptionResolver: ExceptionResolver,
	): H

	private class DiffCallback : DiffUtil.ItemCallback<ReaderItem>() {

		override fun areItemsTheSame(oldItem: ReaderItem, newItem: ReaderItem): Boolean = when {
			oldItem is ReaderItem.Page && newItem is ReaderItem.Page ->
				oldItem.page.id == newItem.page.id &&
					oldItem.page.chapterId == newItem.page.chapterId &&
					oldItem.page.isSecondHalf == newItem.page.isSecondHalf

			oldItem is ReaderItem.ChapterBreak && newItem is ReaderItem.ChapterBreak ->
				oldItem.finishedChapterId == newItem.finishedChapterId &&
					oldItem.nextChapterId == newItem.nextChapterId &&
					oldItem.slot == newItem.slot &&
					(oldItem.slot != ChapterBreakSlot.PADDING || oldItem.anchorSourceIndex == newItem.anchorSourceIndex)

			else -> false
		}

		override fun areContentsTheSame(oldItem: ReaderItem, newItem: ReaderItem): Boolean {
			return oldItem == newItem
		}
	}

	companion object {
		private const val VIEW_TYPE_PAGE = 0
		private const val VIEW_TYPE_CHAPTER_BREAK = 1
	}
}

/**
 * Pure list transform backing [BaseReaderAdapter]: expands split wide pages and, when
 * [insertChapterBreaks] is enabled, inserts chapter break items at every chapter boundary.
 */
internal fun buildReaderItems(
	items: List<ReaderPage>,
	splitPages: Set<ReaderPage> = emptySet(),
	wholePage: ReaderPage? = null,
	isReversed: Boolean = false,
	isDoublePage: Boolean = false,
	insertChapterBreaks: Boolean = false,
): List<ReaderItem> {
	if (items.isEmpty()) return emptyList()
	val result = ArrayList<ReaderItem>(items.size + splitPages.size + 4)
	// Build pairs in reading order, so padding always follows a lone page.
	// RTL source positions already run backwards and stay valid as anchors.
	val indices = if (isReversed) items.indices.reversed() else items.indices
	for (index in indices) {
		val page = items[index]
		val prevIndex = index - indices.step
		val prev = items.getOrNull(prevIndex)
		val chapterBreak = insertChapterBreaks && prev != null && prev.chapterId != page.chapterId
		val split = page in splitPages
		if (isDoublePage && (chapterBreak || split) && result.size % 2 != 0 && prev != null) {
			result.add(ReaderItem.ChapterBreak(prev.chapterId, page.chapterId, ChapterBreakSlot.PADDING, prevIndex))
		}
		if (chapterBreak) {
			if (isDoublePage) {
				result.add(ReaderItem.ChapterBreak(prev.chapterId, page.chapterId, ChapterBreakSlot.FINISHED, prevIndex))
				result.add(ReaderItem.ChapterBreak(prev.chapterId, page.chapterId, ChapterBreakSlot.NEXT, prevIndex))
			} else {
				result.add(ReaderItem.ChapterBreak(prev.chapterId, page.chapterId, ChapterBreakSlot.FULL, prevIndex))
			}
		}
		if (!split) {
			result.add(ReaderItem.Page(page))
			continue
		}
		val secondHalf = page.copy(isSecondHalf = true)
		if (wholePage != null && (wholePage == page || wholePage == secondHalf)) {
			result.add(ReaderItem.Page(wholePage))
		} else {
			result.add(ReaderItem.Page(page))
			result.add(ReaderItem.Page(secondHalf))
		}
	}
	// A lone final page otherwise snaps back alongside half of the preceding spread.
	if (isDoublePage && result.size % 2 != 0) {
		val last = items[indices.last]
		result.add(ReaderItem.ChapterBreak(last.chapterId, last.chapterId, ChapterBreakSlot.PADDING, indices.last))
	}
	return if (isReversed) result.asReversed() else result
}
