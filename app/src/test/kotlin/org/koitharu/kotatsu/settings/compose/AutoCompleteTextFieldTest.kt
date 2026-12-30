package org.koitharu.kotatsu.settings.compose

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.assertEquals
import org.junit.Test

class AutoCompleteTextFieldTest {

	/** The cursor is the `|` in [text], both in what goes in and in what comes out. */
	private fun complete(text: String, suggestion: String): String {
		val value = TextFieldValue(text.replace("|", ""), TextRange(text.indexOf('|')))
		val result = value.completeWord(suggestion)
		assertEquals(result.selection.start, result.selection.end)
		return result.text.replaceRange(result.selection.end, result.selection.end, "|")
	}

	private fun word(text: String): String {
		val cursor = text.indexOf('|')
		return text.substring(wordStart(text.replace("|", ""), cursor), cursor)
	}

	@Test
	fun `suggestions are for the word after the last comma`() {
		assertEquals("ac", word("ac|"))
		assertEquals("ro", word("Action,   ro|"))
		assertEquals("slice of", word("Action, slice of|"))
		assertEquals("", word("Action, |"))
		assertEquals("", word("Action,|"))
		assertEquals("", word("|Action"))
		assertEquals("", word("|"))
	}

	@Test
	fun `only what is before the cursor counts`() {
		assertEquals("Act", word("Act|ion, Romance"))
		assertEquals("Rom", word("Action, Rom|ance, Horror"))
	}

	@Test
	fun `picking replaces only the word being typed`() {
		assertEquals("Action, |", complete("ac|", "Action"))
		assertEquals("Action, Romance, |", complete("Action, ro|", "Romance"))
		assertEquals("Action,Romance, |", complete("Action,ro|", "Romance"))
		assertEquals("Action, Romance, |, Horror", complete("Action, ro|, Horror", "Romance"))
	}

	@Test
	fun `a suggestion that ends with a comma gets no second one`() {
		assertEquals("Action,|", complete("ac|", "Action,"))
	}
}
