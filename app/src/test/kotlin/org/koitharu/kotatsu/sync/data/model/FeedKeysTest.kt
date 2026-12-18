package org.koitharu.kotatsu.sync.data.model

import org.junit.Assert.assertEquals
import org.junit.Test

class FeedKeysTest {

	@Test
	fun feedKeyIgnoresOrderAndFormat() {
		assertEquals(FeedKeys.of(5, "3\n1\n2", ""), FeedKeys.of(5, " 2\n3\n1\n", "whatever"))
		assertEquals(FeedKeys.of(5, "", "Ch 2\nch 1"), FeedKeys.of(5, "", "ch 1\nCh 2"))
		assertEquals(FeedKeys.of(-7, "2\n1", ""), FeedKeys.ofRaw("-7:1\n2"))
		assertEquals(FeedKeys.of(7, "", "Ch 1"), FeedKeys.ofRaw("7:t:Ch 1"))
	}
}
