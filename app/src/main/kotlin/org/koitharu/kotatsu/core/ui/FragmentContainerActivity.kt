package org.koitharu.kotatsu.core.ui

import android.content.res.Configuration
import android.os.Bundle
import android.view.View
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.fragment.app.commit
import com.google.android.material.appbar.AppBarLayout
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.topbar.showTopBar
import org.koitharu.kotatsu.databinding.ActivityContainerBinding
import org.koitharu.kotatsu.main.ui.owners.AppBarOwner

@AndroidEntryPoint
abstract class FragmentContainerActivity(private val fragmentClass: Class<out Fragment>) :
	BaseActivity(),
	AppBarOwner {

	final override lateinit var appBar: AppBarLayout
		private set

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		val viewBinding = ActivityContainerBinding.inflate(layoutInflater)
		appBar = viewBinding.appbar
		setContentView(viewBinding.root)
		// No room for a big title in landscape
		val config = resources.configuration
		val isWideLandscape = config.screenWidthDp >= 600 && config.orientation == Configuration.ORIENTATION_LANDSCAPE
		appBar.showTopBar(createTopBar(isCollapsing = !isWideLandscape))
		val fm = supportFragmentManager
		if (fm.findFragmentById(R.id.container) == null) {
			fm.commit {
				setReorderingAllowed(true)
				replace(R.id.container, fragmentClass, getFragmentExtras())
			}
		}
	}

	override fun onApplyWindowInsets(v: View, insets: WindowInsetsCompat): WindowInsetsCompat {
		val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
		appBar.updatePadding(
			left = bars.left,
			right = bars.right,
			top = bars.top,
		)
		return insets
	}

	protected open fun getFragmentExtras(): Bundle? = intent.extras
}
