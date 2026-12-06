package org.koitharu.kotatsu.reader.ui.epub

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import org.koitharu.kotatsu.core.logs.breadcrumb

/** Two attached, opaque-covered neighbouring chapter renderers, never a full-book cache. */
internal class PublisherWarmPool(
	private val host: FrameLayout,
	private val create: () -> PublisherHtmlView,
	private val active: () -> PublisherHtmlView?,
	private val activate: (PublisherHtmlView) -> Unit,
	private val margin: () -> Int,
	private val rtl: () -> Boolean,
	private val animations: () -> Boolean,
) {
	private val views = LinkedHashMap<Int, PublisherHtmlView>()
	private var request: Runnable? = null
	private var animator: ValueAnimator? = null
	private var outgoing: PublisherHtmlView? = null
	private var incoming: PublisherHtmlView? = null
	private var clearing = false

	fun schedule(web: PublisherHtmlView) {
		if (clearing || !web.canPrepareNeighbours || animator != null || request != null) return
		val currentChapter = web.chapter
		val targets = listOfNotNull(web.adjacentChapter(1)?.let { it to 0.0 }, web.adjacentChapter(-1)?.let { it to 1.0 })
		if (targets.all { (index, fraction) -> views[index]?.let { it.chapterLoadFailed || it.preparedFor(web, index, fraction) } == true }) return
		if (views.values.any { it.chapter in targets.map { target -> target.first } && !it.hasStablePosition && !it.chapterLoadFailed }) return
		val task = Runnable {
			request = null
			if (active() !== web || web.chapter != currentChapter || !web.canPrepareNeighbours || animator != null) return@Runnable
			val keep = targets.map { it.first }.toSet()
			for (index in views.keys.toList()) if (index !in keep) views.remove(index)?.dispose(clearRemote = false)
			for ((index, fraction) in targets) {
				val existing = views[index]
				if (existing != null) {
					if (existing.chapterLoadFailed || !existing.hasStablePosition || existing.preparedFor(web, index, fraction)) continue
					if (existing.matchesPreparedLayout(web)) {
						existing.seek(fraction)
						continue
					}
					views.remove(index)?.dispose(clearRemote = false)
				}
				val standby = create()
				standby.warmStandby = true
				standby.translationZ = -1f
				standby.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
				views[index] = standby
				host.addView(standby, FrameLayout.LayoutParams(-1, -1).apply { topMargin = margin() })
				standby.prepareLike(web)
				standby.open(index, fraction)
				breadcrumb("HtmlReader") { "warm chapter start index=$index fraction=$fraction" }
				break // Prepare one neighbour at a time to avoid concurrent layout spikes.
			}
		}
		request = task
		host.postDelayed(task, 350L)
	}

	fun swap(old: PublisherHtmlView, index: Int, fraction: Double, animate: Boolean): Boolean {
		if (active() !== old || animator != null || !old.canPrepareNeighbours) return false
		val next = views[index] ?: return false
		if (!next.preparedFor(old, index, fraction)) {
			breadcrumb("HtmlReader") { "warm chapter miss index=$index" }
			return false
		}
		val started = android.os.SystemClock.uptimeMillis()
		views.remove(index)
		request?.let(host::removeCallbacks)
		request = null
		old.warmStandby = true
		old.parkForBoundary()
		old.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
		next.warmStandby = false
		next.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
		next.translationZ = 1f
		outgoing = old
		incoming = next
		val direction = if ((index > old.chapter) != rtl()) 1 else -1
		val distance = host.width * direction.toFloat()
		fun finish() {
			if (outgoing !== old) return
			animator = null
			outgoing = null
			incoming = null
			next.translationX = 0f
			next.translationZ = 0f
			old.translationX = 0f
			old.translationZ = -1f
			if (!clearing && active() === next) {
				views.put(old.chapter, old)?.takeIf { it !== old }?.dispose(clearRemote = false)
				old.seek(if (old.chapter < index) 1.0 else 0.0)
				schedule(next)
			} else old.dispose(clearRemote = false)
			breadcrumb("HtmlReader") { "warm chapter settled index=$index elapsedMs=${android.os.SystemClock.uptimeMillis()-started}" }
		}
		breadcrumb("HtmlReader") { "warm chapter hit index=$index page=${next.pageIndex}" }
		if (animate && animations() && distance != 0f) {
			next.translationX = distance
			animator = ValueAnimator.ofFloat(0f, 1f).apply {
				duration = 210L
				interpolator = DecelerateInterpolator()
				addUpdateListener {
					val p = it.animatedValue as Float
					old.translationX = -distance * p
					next.translationX = distance * (1f - p)
				}
				addListener(object : AnimatorListenerAdapter() {
					override fun onAnimationEnd(animation: Animator) = finish()
				})
			}
			activate(next)
			animator?.start()
		} else {
			activate(next)
			finish()
		}
		return true
	}

	fun finishAnimation() { animator?.end() }

	// Reuse the attached documents for info-bar/inset changes. Their own size
	// callbacks will repaginate them; handoff requires a completed matching layout.
	fun resize(topMargin: Int) {
		finishAnimation()
		request?.let(host::removeCallbacks)
		request = null
		for (view in views.values) {
			val params = view.layoutParams as? FrameLayout.LayoutParams ?: continue
			if (params.topMargin == topMargin) continue
			params.topMargin = topMargin
			view.layoutParams = params
		}
		breadcrumb("HtmlReader") { "warm chapter resize retained=${views.size} margin=$topMargin" }
	}

	fun clear() {
		clearing = true
		request?.let(host::removeCallbacks)
		request = null
		animator?.cancel()
		animator = null
		outgoing?.dispose(clearRemote = false)
		outgoing = null
		incoming?.translationX = 0f
		incoming?.translationZ = 0f
		incoming = null
		views.values.toList().forEach { it.dispose(clearRemote = false) }
		views.clear()
		clearing = false
	}
}
