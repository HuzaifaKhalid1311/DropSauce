package org.koitharu.kotatsu.stats.ui.sheet

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.fragment.app.viewModels
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.core.nav.router
import org.koitharu.kotatsu.core.ui.sheet.BaseAdaptiveSheet

@AndroidEntryPoint
class MangaStatsSheet : BaseAdaptiveSheet() {

	private val viewModel: MangaStatsViewModel by viewModels()

	@Composable
	override fun Content() {
		val context = LocalContext.current
		val buckets by viewModel.buckets.collectAsState()
		val startDate by viewModel.startDate.collectAsState()
		val pages by viewModel.totalPagesRead.collectAsState()
		val days by viewModel.daysRead.collectAsState()

		MangaStatsContent(
			title = viewModel.manga.title,
			subtitle = startDate?.format(context),
			buckets = buckets,
			pagesRead = pages,
			daysRead = days,
			bottomInset = with(LocalDensity.current) { bottomInset.toDp() },
			onOpenClick = { router.openDetails(viewModel.manga) },
		)
	}
}
