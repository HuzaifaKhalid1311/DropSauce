package org.koitharu.kotatsu.reader.ui.epub

import android.graphics.Typeface
import android.os.Build
import android.text.Layout
import android.text.Selection
import android.text.Spannable
import android.text.SpannableString
import android.text.Spanned
import android.text.style.StyleSpan
import android.view.View.MeasureSpec
import android.widget.FrameLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The tint and the handles of a selection have to sit on the words of a justified line. */
@RunWith(AndroidJUnit4::class)
class EpubSelectableTextViewTest {

	private val instrumentation = InstrumentationRegistry.getInstrumentation()

	@Test
	fun tintAndHandlesFollowJustifiedText() = instrumentation.runOnMainSync {
		check("The quick reader selected a sentence near the edge of the page. ".repeat(12), direction = 1)
	}

	@Test
	fun tintAndHandlesFollowRightToLeftText() = instrumentation.runOnMainSync {
		check("הקורא בחר משפט ליד קצה העמוד בזמן שחשב על הפסקאות. ".repeat(12), direction = -1)
	}

	@Test
	fun tintAndHandlesFollowMixedDirections() = instrumentation.runOnMainSync {
		check("הקורא reader בחר משפט paragraphs ליד comfortable העמוד ".repeat(12), direction = -1)
	}

	@Test
	fun tintAndHandlesFollowLinesEndingInADash() = instrumentation.runOnMainSync {
		check("a well—known story—teller told it—slowly—to every—one near—by ".repeat(12), direction = 1)
	}

	private fun check(string: String, direction: Int) {
		val text = SpannableString(string)
		// Half of every word is bold, as with bionic reading
		Regex("\\S+").findAll(string).forEach {
			text.setSpan(
				StyleSpan(Typeface.BOLD), it.range.first, it.range.first + (it.value.length + 1) / 2,
				Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
			)
		}
		val view = EpubSelectableTextView(instrumentation.targetContext)
		view.textSize = 20f
		view.breakStrategy = Layout.BREAK_STRATEGY_HIGH_QUALITY
		view.justificationMode = Layout.JUSTIFICATION_MODE_INTER_WORD
		view.setTextIsSelectable(true)
		view.text = text
		val parent = FrameLayout(view.context)
		parent.addView(view)
		parent.measure(MeasureSpec.makeMeasureSpec(900, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
		parent.layout(0, 0, parent.measuredWidth, parent.measuredHeight)

		val lines = view.lineEnds()
		assertTrue(lines.size > 5)
		for (line in 0 until lines.lastIndex) {
			val end = string.substring(0, lines[line]).trimEnd().length
			val lineStart = view.layout.getLineStart(line)
			val edge = if (direction > 0) view.layout.width.toFloat() else 0f
			assertEquals("start of line $line", view.layout.width - edge, view.correctedHorizontal(lineStart, line), 1.5f)
			if (end < lines[line]) {
				assertEquals("end of line $line", edge, view.correctedHorizontal(end, line), 1.5f)
			} else {
				val last = view.paint.measureText(string, end - 1, end)
				assertEquals("end of line $line", edge - direction * last, view.correctedHorizontal(end - 1, line), 2.5f)
			}
		}

		// A tap finds the letter it is on, everywhere in the line
		for (at in string.indices.filter { string[it].isLetter() }) {
			val line = view.layout.getLineForOffset(at)
			val y = (view.layout.getLineTop(line) + view.layout.getLineBottom(line)) / 2f
			val width = view.paint.measureText(string, at, at + 1)
			for (part in listOf(0.2f, 0.7f)) {
				val x = view.correctedHorizontal(at, line) + width * (if (view.layout.isRtlCharAt(at)) -part else part)
				if (view.layout.isRtlCharAt(at) == (direction < 0)) {
					assertEquals("${string[at]} in line $line", at, view.characterAt(x, y))
				}
			}
		}

		view.performLongClick(450f, view.height / 2f)
		Selection.setSelection(view.text as Spannable, 0, 3)
		assertEquals("line breaks", lines, view.lineEnds())
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
			for (word in Regex("\\S+").findAll(string)) {
				val line = view.layout.getLineForOffset(word.range.first)
				// Android puts the handle here
				val handle = view.layout.getPrimaryHorizontal(word.range.first)
				assertEquals(word.value, view.correctedHorizontal(word.range.first, line), handle, 1.5f)
			}
		}
	}

	private fun EpubSelectableTextView.lineEnds() = List(layout.lineCount) { layout.getLineEnd(it) }
}
