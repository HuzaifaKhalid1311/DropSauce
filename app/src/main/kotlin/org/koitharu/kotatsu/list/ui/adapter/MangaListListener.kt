package org.koitharu.kotatsu.list.ui.adapter

import org.koitharu.kotatsu.core.ui.widgets.TipView

interface MangaListListener : MangaDetailsClickListener, ListStateHolderListener, ListHeaderClickListener,
	TipView.OnButtonClickListener, QuickFilterClickListener
